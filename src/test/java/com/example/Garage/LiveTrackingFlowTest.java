package com.example.Garage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/**
 * End-to-end API tests for live tracking, the EN_ROUTE status, completion codes (OTP) and the
 * Server-Sent Events stream. Each test builds its own garage/users at a unique location.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LiveTrackingFlowTest {

    private static final AtomicInteger SEQ = new AtomicInteger(1000);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private record Resp(int status, JsonNode body) {}

    private Resp call(MockHttpServletRequestBuilder req, String token, Object body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        MvcResult r = mvc.perform(req).andReturn();
        String text = r.getResponse().getContentAsString();
        JsonNode node = null;
        if (!text.isBlank()) {
            try { node = json.readTree(text); } catch (Exception e) { node = json.getNodeFactory().textNode(text); }
        }
        return new Resp(r.getResponse().getStatus(), node);
    }

    private String user(String role) throws Exception {
        String name = "lt" + SEQ.incrementAndGet() + "_" + System.nanoTime() % 100_000;
        assertThat(call(post("/auth/register"), null, Map.of("username", name, "email", name + "@test.dev",
                "password", "pass1234", "phone", "+919811112222", "roles", new String[]{role})).status()).isEqualTo(200);
        return call(post("/auth/login"), null, Map.of("username", name, "password", "pass1234")).body().get("token").asText();
    }

    /** One garage with a priced job, a technician, and a customer booking that is ASSIGNED. */
    private class Trip {
        String owner, customer, tech;
        long garageId, bookingId;
        double lat, lng;

        Trip() throws Exception {
            owner = user("ROLE_GARAGE_OWNER");
            customer = user("ROLE_USER");
            tech = user("ROLE_GARAGE_MEMBER");
            int n = SEQ.incrementAndGet();
            lat = -55 + (n % 110);
            lng = -165 + (n * 11 % 330);
            long fault = call(get("/api/fault-types"), owner, null).body().get(0).get("id").asLong();
            long vtype = call(get("/api/vehicle-types"), owner, null).body().get(0).get("id").asLong();
            garageId = call(post("/api/garages"), owner, Map.of("name", "LT garage " + n, "address", "1 Road",
                    "latitude", lat, "longitude", lng, "dailyCapacity", 10)).body().get("id").asLong();
            call(post("/api/garages/" + garageId + "/prices"), owner, Map.of("faultTypeId", fault, "vehicleTypeId", vtype, "price", 300));
            long memberId = call(post("/api/garage-members/join"), tech, Map.of("garageId", garageId)).body().get("id").asLong();
            assertThat(call(patch("/api/garage-members/" + memberId + "/approve"), owner, null).status()).isEqualTo(200);
            long vehicle = call(post("/api/vehicles"), customer, Map.of("vehicleTypeId", vtype)).body().get("id").asLong();
            Resp b = call(post("/api/bookings/place"), customer, Map.of("garageId", garageId, "faultTypeId", fault,
                    "vehicleId", vehicle, "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Highway km 12",
                    "serviceLatitude", lat, "serviceLongitude", lng));
            assertThat(b.body().get("status").asText()).isEqualTo("ASSIGNED");
            bookingId = b.body().get("id").asLong();
        }

        JsonNode customerView() throws Exception {
            for (JsonNode b : call(get("/api/bookings/my"), customer, null).body()) if (b.get("id").asLong() == bookingId) return b;
            throw new AssertionError("booking not found");
        }

        String code() throws Exception { return customerView().get("completionCode").asText(); }

        Resp tech(String action) throws Exception { return call(patch("/api/jobs/" + bookingId + "/" + action), tech, null); }

        Resp complete(String code) throws Exception {
            return call(patch("/api/jobs/" + bookingId + "/complete"), tech, Map.of("code", code));
        }

        Resp tracking(String token) throws Exception { return call(get("/api/bookings/" + bookingId + "/tracking"), token, null); }

        Resp moveTech(double la, double lo) throws Exception {
            return call(put("/api/jobs/location"), tech, Map.of("latitude", la, "longitude", lo));
        }
    }

    private static String wrong(String code) {
        return code.equals("0000") ? "1111" : "0000";
    }

    // ------------------------------------------------------------------ full journey

    @Test
    void customerTracksTechnicianAndConfirmsWithCode() throws Exception {
        Trip t = new Trip();

        // the customer sees a 4-digit code as soon as a technician is assigned
        String code = t.code();
        assertThat(code).matches("\\d{4}");

        // set off: ASSIGNED -> EN_ROUTE, customer is told
        Resp depart = t.tech("depart");
        assertThat(depart.status()).isEqualTo(200);
        assertThat(depart.body().get("status").asText()).isEqualTo("EN_ROUTE");
        JsonNode notes = call(get("/api/notifications"), t.customer, null).body();
        assertThat(notes.get(0).get("message").asText()).contains("on the way");

        // before the first GPS fix there is nothing to show yet
        Resp before = t.tracking(t.customer);
        assertThat(before.status()).isEqualTo(200);
        assertThat(before.body().get("technicianLatitude").isNull()).isTrue();
        assertThat(before.body().get("etaMinutes").isNull()).isTrue();

        // technician reports a position ~2.2 km north of the customer
        assertThat(t.moveTech(t.lat + 0.02, t.lng).status()).isEqualTo(200);
        JsonNode track = t.tracking(t.customer).body();
        assertThat(track.get("status").asText()).isEqualTo("EN_ROUTE");
        assertThat(track.get("technicianLatitude").asDouble()).isEqualTo(t.lat + 0.02);
        assertThat(track.get("distanceKm").asDouble()).isBetween(2.0, 2.5);
        assertThat(track.get("etaMinutes").asInt()).isBetween(5, 10);
        assertThat(track.get("stale").asBoolean()).isFalse();

        // moving closer lowers distance and ETA
        t.moveTech(t.lat + 0.005, t.lng);
        JsonNode closer = t.tracking(t.customer).body();
        assertThat(closer.get("distanceKm").asDouble()).isLessThan(track.get("distanceKm").asDouble());
        assertThat(closer.get("etaMinutes").asInt()).isLessThanOrEqualTo(track.get("etaMinutes").asInt());

        // the garage owner can follow too
        assertThat(t.tracking(t.owner).status()).isEqualTo(200);

        // arrived: EN_ROUTE -> IN_PROGRESS; no ETA once on site
        assertThat(t.tech("accept").body().get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(t.tracking(t.customer).body().get("etaMinutes").isNull()).isTrue();

        // wrong code is refused, right code completes
        Resp bad = t.complete(wrong(code));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.body().get("error").asText()).contains("doesn't match").contains("4 tries left");
        Resp done = t.complete(code);
        assertThat(done.status()).isEqualTo(200);
        assertThat(done.body().get("status").asText()).isEqualTo("COMPLETED");

        // once completed the code is no longer shown and tracking stops
        assertThat(t.customerView().get("completionCode").isNull()).isTrue();
        assertThat(t.tracking(t.customer).status()).isEqualTo(409);
        assertThat(call(get("/api/garage-members/me"), t.tech, null).body().get("activeJobs").asInt()).isZero();
    }

    // ------------------------------------------------------------------ code secrecy

    @Test
    void completionCodeIsOnlyVisibleToTheCustomer() throws Exception {
        Trip t = new Trip();
        String code = t.code();

        String techJobs = mvc.perform(get("/api/jobs/assigned").header("Authorization", "Bearer " + t.tech))
                .andReturn().getResponse().getContentAsString();
        String ownerBookings = mvc.perform(get("/api/bookings/garage/" + t.garageId).header("Authorization", "Bearer " + t.owner))
                .andReturn().getResponse().getContentAsString();
        String departJson = mvc.perform(patch("/api/jobs/" + t.bookingId + "/depart").header("Authorization", "Bearer " + t.tech))
                .andReturn().getResponse().getContentAsString();

        for (String body : new String[]{techJobs, ownerBookings, departJson}) {
            assertThat(body).doesNotContain("completionOtp");
            JsonNode node = json.readTree(body);
            JsonNode booking = node.isArray() ? node.get(0) : node;
            assertThat(booking.get("completionCode").isNull()).as(body).isTrue();
        }
        // the technician's own notifications never contain it either
        assertThat(call(get("/api/notifications"), t.tech, null).body().toString()).doesNotContain(code);
    }

    @Test
    void fiveWrongCodesIssueANewCodeToTheCustomer() throws Exception {
        Trip t = new Trip();
        t.tech("accept");
        String original = t.code();

        for (int i = 1; i <= 4; i++) {
            Resp r = t.complete(wrong(original));
            assertThat(r.status()).isEqualTo(400);
            assertThat(r.body().get("error").asText()).contains((5 - i) + (i == 4 ? " try left" : " tries left"));
        }
        Resp fifth = t.complete(wrong(original));
        assertThat(fifth.status()).isEqualTo(400);
        assertThat(fifth.body().get("error").asText()).contains("new code");

        String fresh = t.code();
        assertThat(fresh).matches("\\d{4}");
        JsonNode notes = call(get("/api/notifications"), t.customer, null).body();
        assertThat(notes.get(0).get("message").asText()).contains("new code").contains(fresh);

        if (!fresh.equals(original)) assertThat(t.complete(original).status()).isEqualTo(400);
        assertThat(t.complete(fresh).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ rules & permissions

    @Test
    void statusTransitionsAreEnforced() throws Exception {
        Trip t = new Trip();
        String code = t.code();
        assertThat(t.complete(code).status()).isEqualTo(409);            // not started yet
        assertThat(t.tracking(t.customer).status()).isEqualTo(409);      // not on the way yet
        assertThat(t.tech("depart").status()).isEqualTo(200);
        assertThat(t.tech("depart").status()).isEqualTo(409);            // already on the way
        assertThat(t.tech("accept").status()).isEqualTo(200);
        assertThat(t.tech("depart").status()).isEqualTo(409);            // already working

        // completing without a code, or a malformed one, is a validation error
        assertThat(call(patch("/api/jobs/" + t.bookingId + "/complete"), t.tech, Map.of()).status()).isEqualTo(400);
        assertThat(t.complete("12a4").status()).isEqualTo(400);
        assertThat(call(patch("/api/jobs/" + t.bookingId + "/complete"), t.tech, null).status()).isEqualTo(400);
    }

    @Test
    void onlyTheCustomerAndGarageOwnerCanTrack() throws Exception {
        Trip t = new Trip();
        t.tech("depart");
        assertThat(t.tracking(user("ROLE_USER")).status()).isEqualTo(403);
        assertThat(t.tracking(user("ROLE_GARAGE_OWNER")).status()).isEqualTo(403);
        assertThat(t.tracking(t.tech).status()).isEqualTo(403);          // technicians use their own app
        assertThat(t.tracking(null).status()).isEqualTo(401);

        // another technician can't move this job forward
        Trip other = new Trip();
        assertThat(call(patch("/api/jobs/" + t.bookingId + "/accept"), other.tech, null).status()).isEqualTo(403);
    }

    @Test
    void positionFromAnEarlierTripIsNotShownOnANewTrip() throws Exception {
        Trip t = new Trip();
        // the technician's last known position is from before this trip started
        t.moveTech(t.lat + 0.03, t.lng);
        backdateTechLocation(t, 2); // recent, but still before this trip started

        t.tech("depart");
        JsonNode track = t.tracking(t.customer).body();
        assertThat(track.get("technicianLatitude").isNull()).as(track.toString()).isTrue();
        assertThat(track.get("etaMinutes").isNull()).isTrue();

        // a fresh report during the trip is shown
        t.moveTech(t.lat + 0.01, t.lng);
        assertThat(t.tracking(t.customer).body().get("etaMinutes").isNull()).isFalse();
    }

    @Autowired com.example.Garage.Repository.GarageMemberRepo garageMemberRepo;

    /** Pretend the technician's last GPS fix is `minutes` old (as if it came from an earlier job). */
    private void backdateTechLocation(Trip t, int minutes) throws Exception {
        long memberId = call(get("/api/garage-members/me"), t.tech, null).body().get("id").asLong();
        var m = garageMemberRepo.findById(memberId).orElseThrow();
        m.setLocationUpdatedAt(java.time.LocalDateTime.now().minusMinutes(minutes));
        garageMemberRepo.save(m);
    }

    @Test
    void locationUpdatesAreValidatedAndTechnicianOnly() throws Exception {
        Trip t = new Trip();
        assertThat(t.moveTech(120, 10).status()).isEqualTo(400);
        assertThat(t.moveTech(10, 200).status()).isEqualTo(400);
        assertThat(call(put("/api/jobs/location"), t.customer, Map.of("latitude", 1, "longitude", 1)).status()).isEqualTo(403);
        assertThat(call(put("/api/jobs/location"), t.tech, Map.of("latitude", 1)).status()).isEqualTo(400);
        assertThat(t.moveTech(t.lat, t.lng).status()).isEqualTo(200);
    }

    @Test
    void cancellingAnEnRouteJobFreesTheTechnician() throws Exception {
        Trip t = new Trip();
        t.tech("depart");
        assertThat(call(get("/api/garage-members/me"), t.tech, null).body().get("activeJobs").asInt()).isEqualTo(1);
        assertThat(call(patch("/api/bookings/" + t.bookingId + "/cancel"), t.customer, null).body().get("status").asText()).isEqualTo("CANCELLED");
        assertThat(call(get("/api/garage-members/me"), t.tech, null).body().get("activeJobs").asInt()).isZero();
        assertThat(t.customerView().get("completionCode").isNull()).isTrue();
    }

    // ------------------------------------------------------------------ live stream

    @Test
    void liveStreamPushesBookingNotificationAndLocationEvents() throws Exception {
        Trip t = new Trip();

        MvcResult stream = mvc.perform(get("/api/stream").header("Authorization", "Bearer " + t.customer)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        assertThat(stream.getResponse().getContentAsString()).contains("event:ready");

        t.tech("depart");
        t.moveTech(t.lat + 0.01, t.lng);

        String events = stream.getResponse().getContentAsString();
        assertThat(events).contains("event:booking").contains("\"status\":\"EN_ROUTE\"")
                .contains("\"bookingId\":" + t.bookingId);
        assertThat(events).contains("event:notification").contains("on the way");
        assertThat(events).contains("event:location").contains("\"etaMinutes\"");
    }

    @Test
    void liveStreamOnlyCarriesYourOwnEvents() throws Exception {
        Trip mine = new Trip();
        Trip someoneElse = new Trip();

        MvcResult stream = mvc.perform(get("/api/stream").header("Authorization", "Bearer " + mine.customer)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
        someoneElse.tech("depart");
        someoneElse.moveTech(someoneElse.lat, someoneElse.lng);

        String events = stream.getResponse().getContentAsString();
        assertThat(events).doesNotContain("\"bookingId\":" + someoneElse.bookingId);
        assertThat(events).doesNotContain("event:location");
    }

    @Test
    void liveStreamRequiresLogin() throws Exception {
        assertThat(mvc.perform(get("/api/stream").accept(MediaType.TEXT_EVENT_STREAM)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }
}
