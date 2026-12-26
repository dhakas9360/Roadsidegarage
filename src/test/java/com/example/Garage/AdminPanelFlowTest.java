package com.example.Garage;

import com.example.Garage.service.LiveUpdateService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/**
 * Platform admin panel: the admin account created from ADMIN_* settings, dashboard numbers,
 * blocking accounts, suspending garages and cancelling bookings — plus that nobody else can do any of it.
 */
@SpringBootTest(properties = {
        "app.admin.username=" + AdminPanelFlowTest.ADMIN,
        "app.admin.password=" + AdminPanelFlowTest.ADMIN_PASSWORD})
@AutoConfigureMockMvc
class AdminPanelFlowTest {

    static final String ADMIN = "testadmin";
    static final String ADMIN_PASSWORD = "admin-pass-123";
    private static final AtomicInteger SEQ = new AtomicInteger(5000);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired LiveUpdateService liveUpdateService;

    private record Resp(int status, JsonNode body) {
        String error() { return body == null || body.get("error") == null ? null : body.get("error").asText(); }
    }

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

    private Resp login(String username, String password) throws Exception {
        return call(post("/auth/login"), null, Map.of("username", username, "password", password));
    }

    private String admin() throws Exception {
        Resp r = login(ADMIN, ADMIN_PASSWORD);
        assertThat(r.status()).isEqualTo(200);
        return r.body().get("token").asText();
    }

    /** a fresh account; returns [username, token] */
    private String[] account(String role) throws Exception {
        String name = "ad" + SEQ.incrementAndGet() + "_" + System.nanoTime() % 100_000;
        assertThat(call(post("/auth/register"), null, Map.of("username", name, "email", name + "@test.dev",
                "password", "pass1234", "phone", "+919811113333", "roles", new String[]{role})).status()).isEqualTo(200);
        return new String[]{name, login(name, "pass1234").body().get("token").asText()};
    }

    private long userId(String adminToken, String username) throws Exception {
        for (JsonNode u : call(get("/api/admin/users").param("q", username), adminToken, null).body()) {
            if (u.get("username").asText().equals(username)) return u.get("id").asLong();
        }
        throw new AssertionError("user not listed: " + username);
    }

    private JsonNode adminUser(String adminToken, String username) throws Exception {
        return call(get("/api/admin/users").param("q", username), adminToken, null).body().get(0);
    }

    private JsonNode adminGarage(String adminToken, long garageId) throws Exception {
        for (JsonNode g : call(get("/api/admin/garages"), adminToken, null).body()) if (g.get("id").asLong() == garageId) return g;
        throw new AssertionError("garage not listed: " + garageId);
    }

    private List<String> messages(String token) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode n : call(get("/api/notifications"), token, null).body()) out.add(n.get("message").asText());
        return out;
    }

    /** A priced garage with one technician, and a customer with a vehicle. */
    private class Shop {
        String owner, customer, tech, techName, customerName;
        long garageId, fault, vtype, vehicle;
        double lat, lng;

        Shop() throws Exception {
            owner = account("ROLE_GARAGE_OWNER")[1];
            String[] c = account("ROLE_USER");
            customerName = c[0];
            customer = c[1];
            String[] t = account("ROLE_GARAGE_MEMBER");
            techName = t[0];
            tech = t[1];
            int n = SEQ.incrementAndGet();
            lat = -50 + (n % 100);
            lng = -160 + (n * 13 % 320);
            fault = call(get("/api/fault-types"), owner, null).body().get(0).get("id").asLong();
            vtype = call(get("/api/vehicle-types"), owner, null).body().get(0).get("id").asLong();
            garageId = call(post("/api/garages"), owner, Map.of("name", "Admin test garage " + n, "address", "2 Road",
                    "latitude", lat, "longitude", lng, "dailyCapacity", 10)).body().get("id").asLong();
            call(post("/api/garages/" + garageId + "/prices"), owner, Map.of("faultTypeId", fault, "vehicleTypeId", vtype, "price", 300));
            long memberId = call(post("/api/garage-members/join"), tech, Map.of("garageId", garageId)).body().get("id").asLong();
            assertThat(call(patch("/api/garage-members/" + memberId + "/approve"), owner, null).status()).isEqualTo(200);
            vehicle = call(post("/api/vehicles"), customer, Map.of("vehicleTypeId", vtype)).body().get("id").asLong();
        }

        Resp book() throws Exception {
            return call(post("/api/bookings/place"), customer, Map.of("garageId", garageId, "faultTypeId", fault,
                    "vehicleId", vehicle, "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Ring road",
                    "serviceLatitude", lat, "serviceLongitude", lng));
        }

        boolean visibleNearby() throws Exception {
            for (JsonNode g : call(get("/api/garages/nearby").param("lat", "" + lat).param("lng", "" + lng).param("radiusKm", "1"), customer, null).body()) {
                if (g.get("garage").get("id").asLong() == garageId) return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ access

    @Test
    void nobodyCanSignUpAsAdmin() throws Exception {
        Resp r = call(post("/auth/register"), null, Map.of("username", "wannabe" + System.nanoTime() % 100_000,
                "email", "w" + System.nanoTime() + "@test.dev", "password", "pass1234", "phone", "+919811113333",
                "roles", new String[]{"ROLE_ADMIN"}));
        assertThat(r.status()).isEqualTo(400);
    }

    @Test
    void adminEndpointsAreForAdminsOnly() throws Exception {
        String customer = account("ROLE_USER")[1];
        String owner = account("ROLE_GARAGE_OWNER")[1];
        String tech = account("ROLE_GARAGE_MEMBER")[1];
        for (String path : List.of("/api/admin/stats", "/api/admin/users", "/api/admin/garages", "/api/admin/bookings")) {
            assertThat(call(get(path), null, null).status()).as(path + " without token").isEqualTo(401);
            for (String token : List.of(customer, owner, tech)) {
                assertThat(call(get(path), token, null).status()).as(path).isEqualTo(403);
            }
        }
        assertThat(call(patch("/api/admin/garages/1/suspended"), owner, Map.of("suspended", true)).status()).isEqualTo(403);
        assertThat(call(patch("/api/admin/users/1/enabled"), customer, Map.of("enabled", false)).status()).isEqualTo(403);
    }

    @Test
    void adminAccountComesFromSettingsAndRecordsLogins() throws Exception {
        Resp r = login(ADMIN, ADMIN_PASSWORD);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("roles").toString()).contains("ROLE_ADMIN");

        JsonNode me = adminUser(r.body().get("token").asText(), ADMIN);
        assertThat(me.get("roles").toString()).contains("ROLE_ADMIN");
        assertThat(me.get("lastLoginAt").isNull()).isFalse();
        assertThat(me.get("createdAt").isNull()).isFalse();
        assertThat(me.get("detail").asText()).contains("Platform admin");
        assertThat(me.has("password")).isFalse();
    }

    // ------------------------------------------------------------------ dashboard

    @Test
    void dashboardCountsUsersBookingsAndRevenue() throws Exception {
        String admin = admin();
        JsonNode before = call(get("/api/admin/stats"), admin, null).body();

        Shop s = new Shop(); // +3 accounts (owner, customer, technician), +1 garage
        Resp booking = s.book();
        long bookingId = booking.body().get("id").asLong();
        String code = null;
        for (JsonNode b : call(get("/api/bookings/my"), s.customer, null).body()) {
            if (b.get("id").asLong() == bookingId) code = b.get("completionCode").asText();
        }
        assertThat(call(patch("/api/jobs/" + bookingId + "/accept"), s.tech, null).status()).isEqualTo(200);
        assertThat(call(patch("/api/jobs/" + bookingId + "/complete"), s.tech, Map.of("code", code)).status()).isEqualTo(200);

        JsonNode after = call(get("/api/admin/stats"), admin, null).body();
        assertThat(delta(before, after, "users", "total")).isEqualTo(3);
        assertThat(delta(before, after, "users", "customers")).isEqualTo(1);
        assertThat(delta(before, after, "users", "owners")).isEqualTo(1);
        assertThat(delta(before, after, "users", "technicians")).isEqualTo(1);
        assertThat(delta(before, after, "users", "newLast7Days")).isEqualTo(3);
        assertThat(delta(before, after, "garages", "total")).isEqualTo(1);
        assertThat(delta(before, after, "garages", "technicians")).isEqualTo(1);
        assertThat(delta(before, after, "bookings", "total")).isEqualTo(1);
        assertThat(delta(before, after, "bookings", "completed")).isEqualTo(1);
        assertThat(after.get("bookings").get("byStatus").get("COMPLETED").asLong()
                - before.get("bookings").get("byStatus").get("COMPLETED").asLong()).isEqualTo(1);
        assertThat(after.get("revenue").get("total").asDouble() - before.get("revenue").get("total").asDouble()).isEqualTo(300.0);
        assertThat(after.get("revenue").get("last30Days").asDouble() - before.get("revenue").get("last30Days").asDouble()).isEqualTo(300.0);

        JsonNode days = after.get("last7Days");
        assertThat(days.size()).isEqualTo(7);
        JsonNode today = days.get(6);
        assertThat(today.get("date").asText()).isEqualTo(LocalDate.now().toString());
        assertThat(today.get("bookings").asLong() - before.get("last7Days").get(6).get("bookings").asLong()).isEqualTo(1);

        JsonNode g = adminGarage(admin, s.garageId);
        assertThat(g.get("technicians").asLong()).isEqualTo(1);
        assertThat(g.get("pricedServices").asLong()).isEqualTo(1);
        assertThat(g.get("totalBookings").asLong()).isEqualTo(1);
        assertThat(g.get("completedBookings").asLong()).isEqualTo(1);
        assertThat(g.get("activeBookings").asLong()).isEqualTo(0);
        assertThat(g.get("ownerUsername").isNull()).isFalse();
    }

    private static long delta(JsonNode before, JsonNode after, String group, String field) {
        return after.get(group).get(field).asLong() - before.get(group).get(field).asLong();
    }

    @Test
    void usersCanBeSearchedAndFilteredByRole() throws Exception {
        String admin = admin();
        String[] owner = account("ROLE_GARAGE_OWNER");
        String[] customer = account("ROLE_USER");

        JsonNode byName = call(get("/api/admin/users").param("q", owner[0].toUpperCase()), admin, null).body();
        assertThat(byName.size()).isEqualTo(1);
        assertThat(byName.get(0).get("email").asText()).isEqualTo(owner[0] + "@test.dev");

        JsonNode owners = call(get("/api/admin/users").param("role", "ROLE_GARAGE_OWNER"), admin, null).body();
        List<String> names = new ArrayList<>();
        owners.forEach(u -> names.add(u.get("username").asText()));
        assertThat(names).contains(owner[0]).doesNotContain(customer[0], ADMIN);
        owners.forEach(u -> assertThat(u.get("roles").toString()).contains("ROLE_GARAGE_OWNER"));
    }

    // ------------------------------------------------------------------ blocking accounts

    @Test
    void disabledAccountIsSignedOutAndCannotLogIn() throws Exception {
        String admin = admin();
        String[] c = account("ROLE_USER");
        long id = userId(admin, c[0]);
        assertThat(call(get("/api/bookings/my"), c[1], null).status()).isEqualTo(200);

        // an open live-update stream is closed straight away
        assertThat(call(get("/api/stream"), c[1], null).status()).isEqualTo(200);
        assertThat(liveUpdateService.openStreams(id)).isEqualTo(1);

        Resp off = call(patch("/api/admin/users/" + id + "/enabled"), admin, Map.of("enabled", false));
        assertThat(off.status()).isEqualTo(200);
        assertThat(off.body().get("enabled").asBoolean()).isFalse();
        assertThat(liveUpdateService.openStreams(id)).isZero();

        // the token they already had stops working, with a clear reason
        Resp old = call(get("/api/bookings/my"), c[1], null);
        assertThat(old.status()).isEqualTo(401);
        assertThat(old.error()).contains("disabled");

        // right password: told the account is disabled; wrong password: the usual message, nothing revealed
        Resp right = login(c[0], "pass1234");
        assertThat(right.status()).isEqualTo(403);
        assertThat(right.error()).contains("disabled");
        Resp wrong = login(c[0], "not-the-password");
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(wrong.error()).isEqualTo("Invalid username or password");

        assertThat(call(patch("/api/admin/users/" + id + "/enabled"), admin, Map.of("enabled", true)).status()).isEqualTo(200);
        assertThat(login(c[0], "pass1234").status()).isEqualTo(200);
    }

    @Test
    void adminCannotDisableThemselves() throws Exception {
        String admin = admin();
        Resp r = call(patch("/api/admin/users/" + userId(admin, ADMIN) + "/enabled"), admin, Map.of("enabled", false));
        assertThat(r.status()).isEqualTo(400);
        assertThat(login(ADMIN, ADMIN_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void enabledFlagIsRequiredAndUnknownUserIs404() throws Exception {
        String admin = admin();
        assertThat(call(patch("/api/admin/users/999999/enabled"), admin, Map.of("enabled", false)).status()).isEqualTo(404);
        assertThat(call(patch("/api/admin/users/" + userId(admin, ADMIN) + "/enabled"), admin, Map.of()).status()).isEqualTo(400);
    }

    @Test
    void disabledTechnicianGetsNoNewJobs() throws Exception {
        String admin = admin();
        Shop s = new Shop();
        long techId = userId(admin, s.techName);
        assertThat(call(patch("/api/admin/users/" + techId + "/enabled"), admin, Map.of("enabled", false)).status()).isEqualTo(200);
        assertThat(adminUser(admin, s.techName).get("detail").asText()).contains("(offline)");

        // the garage's only technician is blocked, so the booking waits for a technician
        Resp b = s.book();
        assertThat(b.status()).isEqualTo(200);
        assertThat(b.body().get("status").asText()).isEqualTo("UNASSIGNED");
    }

    // ------------------------------------------------------------------ suspending garages

    @Test
    void suspendedGarageIsHiddenAndTakesNoBookings() throws Exception {
        String admin = admin();
        Shop s = new Shop();
        assertThat(s.visibleNearby()).isTrue();

        Resp off = call(patch("/api/admin/garages/" + s.garageId + "/suspended"), admin, Map.of("suspended", true));
        assertThat(off.status()).isEqualTo(200);
        assertThat(off.body().get("suspended").asBoolean()).isTrue();

        assertThat(s.visibleNearby()).isFalse();
        List<Long> listed = new ArrayList<>();
        call(get("/api/garages"), s.customer, null).body().forEach(g -> listed.add(g.get("id").asLong()));
        assertThat(listed).doesNotContain(s.garageId);

        Resp b = s.book();
        assertThat(b.status()).isEqualTo(409);
        assertThat(b.error()).contains("isn't accepting bookings");

        // the owner still sees it, marked suspended, and was told why
        JsonNode mine = call(get("/api/garages/my"), s.owner, null).body();
        assertThat(mine.get(0).get("suspended").asBoolean()).isTrue();
        assertThat(messages(s.owner)).anyMatch(m -> m.contains("suspended by Mechloo support"));

        assertThat(call(patch("/api/admin/garages/" + s.garageId + "/suspended"), admin, Map.of("suspended", false)).status()).isEqualTo(200);
        assertThat(s.visibleNearby()).isTrue();
        assertThat(s.book().status()).isEqualTo(200);
        assertThat(messages(s.owner)).anyMatch(m -> m.contains("active again"));
    }

    // ------------------------------------------------------------------ bookings

    @Test
    void adminCancelsABookingAndEveryoneIsTold() throws Exception {
        String admin = admin();
        Shop s = new Shop();
        long bookingId = s.book().body().get("id").asLong();

        JsonNode listed = call(get("/api/admin/bookings").param("status", "ASSIGNED"), admin, null).body();
        JsonNode mine = null;
        for (JsonNode b : listed) if (b.get("id").asLong() == bookingId) mine = b;
        assertThat(mine).isNotNull();
        assertThat(mine.get("customerName").asText()).isEqualTo(s.customerName);
        assertThat(mine.get("technicianName").asText()).isEqualTo(s.techName);
        assertThat(mine.has("completionCode") && !mine.get("completionCode").isNull()).isFalse();
        listed.forEach(b -> assertThat(b.get("status").asText()).isEqualTo("ASSIGNED"));

        Resp cancel = call(patch("/api/admin/bookings/" + bookingId + "/cancel"), admin, null);
        assertThat(cancel.status()).isEqualTo(200);
        assertThat(cancel.body().get("status").asText()).isEqualTo("CANCELLED");

        assertThat(messages(s.customer)).anyMatch(m -> m.contains("cancelled by Mechloo support"));
        assertThat(messages(s.owner)).anyMatch(m -> m.contains("cancelled by Mechloo support"));
        assertThat(messages(s.tech)).anyMatch(m -> m.contains("cancelled by Mechloo support"));

        // the technician's slot was freed
        assertThat(call(get("/api/garage-members/me"), s.tech, null).body().get("activeJobs").asInt()).isZero();
        assertThat(call(patch("/api/admin/bookings/" + bookingId + "/cancel"), admin, null).status()).isEqualTo(409);
    }

    @Test
    void bookingStatusFilterRejectsUnknownStatus() throws Exception {
        assertThat(call(get("/api/admin/bookings").param("status", "NOPE"), admin(), null).status()).isEqualTo(400);
    }
}
