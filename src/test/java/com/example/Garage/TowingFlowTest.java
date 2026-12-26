package com.example.Garage;

import com.example.Garage.Model.Tow;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.service.BookingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * End-to-end API tests for towing. Every test gets its own part of the map with two garages: "sender", which has a
 * tow truck, a tow driver and a mechanic who doesn't tow; and "repairer" about 10 km away, which fixes gearboxes.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TowingFlowTest {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final double TEN_KM = 0.09; // degrees of latitude

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired GarageRepo garageRepo;
    @Autowired BookingService bookingService;

    private record Resp(int status, JsonNode body) {
        long id() { return body.get("id").asLong(); }
        Resp ok() { assertThat(status).as(String.valueOf(body)).isBetween(200, 299); return this; }
        void refused(int expected, String saying) {
            assertThat(status).as(String.valueOf(body)).isEqualTo(expected);
            assertThat(body.path("error").asText()).contains(saying);
        }
    }

    private Resp call(String method, String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder req = request(HttpMethod.valueOf(method), path);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        MvcResult r = mvc.perform(req).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode node = null;
        if (!text.isBlank()) {
            try { node = json.readTree(text); } catch (Exception e) { node = json.getNodeFactory().textNode(text); }
        }
        return new Resp(r.getResponse().getStatus(), node);
    }

    private String account(String role) throws Exception {
        String name = "tow" + SEQ.incrementAndGet() + "_" + System.nanoTime() % 100_000;
        call("POST", "/auth/register", null, Map.of("username", name, "email", name + "@test.dev", "password", "pass1234",
                "phone", "+9198" + String.format("%08d", SEQ.incrementAndGet()), "roles", new String[]{role})).ok();
        return call("POST", "/auth/login", null, Map.of("username", name, "password", "pass1234")).ok().body().get("token").asText();
    }

    // ------------------------------------------------------------------ the two garages

    private double lat, lng;
    private long flatTyre, gearbox, hatchback, bike;
    private String senderOwner, driver, mechanic, repairerOwner, repairerMechanic, customer;
    private long sender, repairer, driverMember, mechanicMember, vehicle;

    @BeforeEach
    void twoGarages() throws Exception {
        int n = SEQ.incrementAndGet();
        lat = -50 + (n * 3) % 100;
        lng = -160 + (n * 7) % 320;
        senderOwner = account("ROLE_GARAGE_OWNER");
        repairerOwner = account("ROLE_GARAGE_OWNER");
        flatTyre = idOf("/api/fault-types", "FLAT_TYRE");
        gearbox = idOf("/api/fault-types", "GEARBOX_PROBLEM");
        hatchback = idOf("/api/vehicle-types", "HATCHBACK");
        bike = idOf("/api/vehicle-types", "BIKE");

        sender = garage(senderOwner, "Sender " + n, lat, 5);
        towPrice(sender, senderOwner, hatchback, 800, 5, 25);
        call("POST", "/api/garages/" + sender + "/prices", senderOwner, Map.of("faultTypeId", flatTyre, "vehicleTypeId", hatchback, "price", 300)).ok();
        driver = account("ROLE_GARAGE_MEMBER");
        driverMember = join(driver, sender, senderOwner);
        call("PATCH", "/api/garage-members/" + driverMember + "/tow-driver?canTow=true", senderOwner, null).ok();
        mechanic = account("ROLE_GARAGE_MEMBER");
        mechanicMember = join(mechanic, sender, senderOwner);

        repairer = garage(repairerOwner, "Repairer " + n, lat + TEN_KM, 5);
        call("POST", "/api/garages/" + repairer + "/prices", repairerOwner, Map.of("faultTypeId", gearbox, "vehicleTypeId", hatchback, "price", 9000)).ok();
        repairerMechanic = account("ROLE_GARAGE_MEMBER");
        join(repairerMechanic, repairer, repairerOwner);

        customer = account("ROLE_USER");
        vehicle = vehicle(customer, hatchback);
    }

    private long idOf(String path, String name) throws Exception {
        for (JsonNode n : call("GET", path, senderOwner, null).body()) if (n.get("name").asText().equals(name)) return n.get("id").asLong();
        throw new AssertionError(name + " not found");
    }

    private long garage(String owner, String name, double latitude, int capacity) throws Exception {
        return call("POST", "/api/garages", owner, Map.of("name", name, "address", "Main road", "latitude", latitude, "longitude", lng,
                "dailyCapacity", capacity)).ok().id();
    }

    private void towPrice(long garage, String owner, long vehicleType, int base, int includedKm, int perKm) throws Exception {
        call("PUT", "/api/garages/" + garage + "/tow-prices", owner,
                Map.of("vehicleTypeId", vehicleType, "basePrice", base, "includedKm", includedKm, "perKm", perKm)).ok();
    }

    private long join(String technician, long garage, String owner) throws Exception {
        long id = call("POST", "/api/garage-members/join", technician, Map.of("garageId", garage)).ok().id();
        call("PATCH", "/api/garage-members/" + id + "/approve", owner, null).ok();
        return id;
    }

    private long vehicle(String owner, long type) throws Exception {
        return call("POST", "/api/vehicles", owner, Map.of("vehicleTypeId", type, "model", "Swift", "licensePlate", "RJ23 1234")).ok().id();
    }

    // ------------------------------------------------------------------ steps

    private Resp askForTow(String who, long vehicleId, Object destination, Long faultId) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("garageId", sender, "vehicleId", vehicleId, "appointmentDate", LocalDate.now().toString(),
                "serviceAddress", "Highway km 12", "serviceLatitude", lat, "serviceLongitude", lng));
        if (destination != null) body.put("destination", destination);
        if (faultId != null) body.put("faultTypeId", faultId);
        return call("POST", "/api/tows", who, body);
    }

    /** A tow whose driver is at the vehicle. */
    private long towWithDriverThere() throws Exception {
        long id = askForTow(customer, vehicle, null, null).ok().id();
        job(id, "depart").ok();
        job(id, "accept").ok();
        return id;
    }

    private Resp job(long id, String action) throws Exception { return call("PATCH", "/api/jobs/" + id + "/" + action, driver, null); }

    private Resp suggest(long id, long garageId) throws Exception {
        return call("PUT", "/api/tows/" + id + "/destination", driver, Map.of("garageId", garageId, "faultTypeId", gearbox));
    }

    private int proposal(long id) throws Exception { return booking(customer, id).get("tow").get("proposal").asInt(); }

    private Resp agree(long id) throws Exception { return call("PATCH", "/api/tows/" + id + "/agree?proposal=" + proposal(id), customer, null); }

    private Resp answer(long id, boolean accept) throws Exception {
        return call("PATCH", "/api/tows/" + id + "/garage-answer?accept=" + accept + "&proposal=" + proposal(id), repairerOwner, null);
    }

    private Resp loadVehicle(long id) throws Exception { return call("PATCH", "/api/tows/" + id + "/load", driver, null); }

    private Resp complete(long id, String technician) throws Exception {
        return call("PATCH", "/api/jobs/" + id + "/complete", technician, Map.of("code", booking(customer, id).get("completionCode").asText()));
    }

    private JsonNode booking(String who, long id) throws Exception {
        for (JsonNode b : call("GET", "/api/bookings/my?size=50", who, null).body()) if (b.get("id").asLong() == id) return b;
        throw new AssertionError("booking " + id + " not found");
    }

    private JsonNode options(long id, String who) throws Exception {
        return call("GET", "/api/tows/" + id + "/garages?faultTypeId=" + gearbox, who, null).ok().body();
    }

    private JsonNode incoming() throws Exception { return call("GET", "/api/tows/incoming?garageId=" + repairer, repairerOwner, null).ok().body(); }

    private JsonNode offers() throws Exception {
        return call("GET", "/api/tows/nearby?lat=" + lat + "&lng=" + lng + "&vehicleTypeId=" + hatchback, customer, null).ok().body();
    }

    private String latestNotification(String who) throws Exception {
        return call("GET", "/api/notifications", who, null).body().get(0).get("message").asText();
    }

    private String technicianOf(long id) throws Exception { return booking(customer, id).path("technicianName").asText(null); }

    private String nameOf(String token) throws Exception { return call("GET", "/api/garage-members/me", token, null).body().get("username").asText(); }

    // ------------------------------------------------------------------ the whole way

    @Test
    void aBrokenDownCarIsTowedToTheGarageTheDriverSuggestsAndRepairedThere() throws Exception {
        assertThat(offers()).hasSize(1);
        assertThat(offers().get(0).get("driverFree").asBoolean()).isTrue();
        assertThat(offers().get(0).get("basePrice").asInt()).isEqualTo(800);
        assertThat(offers().get(0).get("price").isNull()).as("no total before there's a destination").isTrue();

        long tow = askForTow(customer, vehicle, null, null).ok().id();
        JsonNode b = booking(customer, tow);
        assertThat(b.get("status").asText()).isEqualTo("ASSIGNED");
        assertThat(b.get("quotedPrice").isNull()).isTrue();
        assertThat(technicianOf(tow)).as("the tow driver, not the mechanic").isEqualTo(nameOf(driver));

        loadVehicle(tow).refused(409, "I'm here");
        job(tow, "depart").ok();
        job(tow, "accept").ok();
        assertThat(latestNotification(customer)).contains("tow truck has arrived").contains("suggest a garage");
        loadVehicle(tow).refused(409, "Pick a garage first");

        // the garage that fixes gearboxes comes first, although the truck's own garage is nearer
        JsonNode options = options(tow, driver);
        assertThat(options.get(0).get("garage").get("id").asLong()).isEqualTo(repairer);
        assertThat(options.get(0).get("repairPrice").asInt()).isEqualTo(9000);
        assertThat(options.get(0).get("km").asInt()).as("10 km in a straight line is about 14 by road").isEqualTo(14);
        assertThat(options.get(0).get("towPrice").asInt()).as("800 for 5 km + 9 km x 25").isEqualTo(1025);
        assertThat(options.get(1).get("garage").get("id").asLong()).isEqualTo(sender);
        assertThat(options.get(1).get("repairPrice").isNull()).isTrue();

        suggest(tow, repairer).ok();
        assertThat(latestNotification(customer)).contains("suggests Repairer").contains("₹1025");
        assertThat(latestNotification(repairerOwner)).contains("take a Swift (gearbox problem)");
        assertThat(booking(customer, tow).get("quotedPrice").isNull()).as("nothing to pay before agreeing").isTrue();
        loadVehicle(tow).refused(409, "customer hasn't agreed");

        agree(tow).ok();
        assertThat(booking(customer, tow).get("quotedPrice").asInt()).isEqualTo(1025);
        loadVehicle(tow).refused(409, "hasn't confirmed");

        assertThat(incoming()).hasSize(1);
        assertThat(incoming().get(0).get("garageAgreed").asBoolean()).isFalse();
        answer(tow, true).ok();
        assertThat(latestNotification(driver)).contains("can take the vehicle").contains("load it");
        assertThat(booking(customer, tow).get("tow").get("ready").asBoolean()).isTrue();
        complete(tow, driver).refused(409, "Load the vehicle");

        loadVehicle(tow).ok();
        assertThat(incoming().get(0).get("onTheTruck").asBoolean()).isTrue();

        // the map now follows the truck to the garage
        call("PUT", "/api/jobs/location", driver, Map.of("latitude", lat + TEN_KM / 2, "longitude", lng)).ok();
        JsonNode track = call("GET", "/api/bookings/" + tow + "/tracking", customer, null).ok().body();
        assertThat(track.get("towingTo").asText()).startsWith("Repairer");
        assertThat(track.get("serviceLatitude").asDouble()).isEqualTo(lat + TEN_KM);
        assertThat(track.get("distanceKm").asDouble()).isEqualTo(5.0);
        assertThat(track.get("etaMinutes").asInt()).isPositive();

        complete(tow, driver).ok();
        assertThat(booking(customer, tow).get("status").asText()).isEqualTo("COMPLETED");
        assertThat(incoming()).isEmpty();

        // the repair is a booking of its own, at the other garage, for the price the customer saw
        JsonNode repair = call("GET", "/api/bookings/my", customer, null).body().get(0);
        assertThat(repair.get("garage").get("id").asLong()).isEqualTo(repairer);
        assertThat(repair.get("atGarage").asBoolean()).isTrue();
        assertThat(repair.get("faultType").get("name").asText()).isEqualTo("GEARBOX_PROBLEM");
        assertThat(repair.get("quotedPrice").asInt()).isEqualTo(9000);
        assertThat(repair.get("status").asText()).isEqualTo("ASSIGNED");
        assertThat(repair.get("technicianName").asText()).isEqualTo(nameOf(repairerMechanic));
        assertThat(repair.get("tow").isNull()).isTrue();

        long repairId = repair.get("id").asLong();
        call("PATCH", "/api/jobs/" + repairId + "/depart", repairerMechanic, null).refused(409, "already at the garage");
        call("PATCH", "/api/jobs/" + repairId + "/accept", repairerMechanic, null).ok();
        assertThat(latestNotification(customer)).contains("Repairer").contains("started working on your gearbox problem");
        call("GET", "/api/bookings/" + repairId + "/tracking", customer, null).refused(409, "Live tracking");
        complete(repairId, repairerMechanic).ok();

        // both can be rated, and the driver's rating goes to the garage that sent the truck
        call("POST", "/api/bookings/" + tow + "/rate", customer, Map.of("rating", 5)).ok();
        call("POST", "/api/bookings/" + repairId + "/rate", customer, Map.of("rating", 3)).ok();
        assertThat(garageRepo.findById(sender).orElseThrow().getRating()).isEqualTo(5.0);
        assertThat(garageRepo.findById(repairer).orElseThrow().getRating()).isEqualTo(3.0);
    }

    @Test
    void whenTheGarageSaysNoItIsNotSuggestedAgain() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        agree(tow).ok();
        answer(tow, false).ok();

        JsonNode b = booking(customer, tow);
        assertThat(b.get("tow").get("name").isNull()).isTrue();
        assertThat(b.get("tow").get("customerAgreed").asBoolean()).isFalse();
        assertThat(b.get("quotedPrice").isNull()).isTrue();
        assertThat(latestNotification(driver)).contains("can't take the vehicle");
        assertThat(latestNotification(customer)).contains("can't take your vehicle");
        assertThat(options(tow, driver)).hasSize(1);
        assertThat(incoming()).isEmpty();
        suggest(tow, repairer).refused(409, "already said it can't");
        loadVehicle(tow).refused(409, "Pick a garage first");

        suggest(tow, sender).ok(); // its own truck, so that garage doesn't need asking
        assertThat(booking(customer, tow).get("tow").get("garageAgreed").asBoolean()).isTrue();
        agree(tow).ok();
        loadVehicle(tow).ok();
    }

    @Test
    void theCustomerDecidesAndNeverAgreesToSomethingTheyDidNotSee() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        int seen = proposal(tow);
        suggest(tow, sender).ok();
        assertThat(latestNotification(repairerOwner)).contains("isn't coming to Repairer");
        call("PATCH", "/api/tows/" + tow + "/agree?proposal=" + seen, customer, null).refused(409, "just changed");
        call("PATCH", "/api/tows/" + tow + "/garage-answer?accept=true&proposal=" + seen, repairerOwner, null).refused(403, "isn't coming to your garage");

        // "choose another": the customer's own pick needs no second yes from them
        call("PUT", "/api/tows/" + tow + "/destination", customer, Map.of("garageId", repairer)).ok();
        JsonNode b = booking(customer, tow);
        assertThat(b.get("tow").get("customerAgreed").asBoolean()).isTrue();
        assertThat(b.get("quotedPrice").asInt()).isEqualTo(1025);
        assertThat(b.get("tow").get("repairPrice").asInt()).as("the driver already said it's the gearbox").isEqualTo(9000);
        assertThat(latestNotification(driver)).contains("wants to go to Repairer");

        // the driver suggesting something else asks the customer again
        suggest(tow, sender).ok();
        assertThat(booking(customer, tow).get("tow").get("customerAgreed").asBoolean()).isFalse();
        assertThat(booking(customer, tow).get("quotedPrice").isNull()).isTrue();
    }

    @Test
    void aCustomerWhoKnowsWhereToGoSeesTheTotalBeforeBooking() throws Exception {
        Map<String, Object> home = Map.of("name", "My house", "address", "Ward 4", "latitude", lat + 2 * TEN_KM, "longitude", lng);
        JsonNode offer = call("GET", "/api/tows/nearby?lat=" + lat + "&lng=" + lng + "&vehicleTypeId=" + hatchback
                + "&dropLat=" + (lat + 2 * TEN_KM) + "&dropLng=" + lng, customer, null).ok().body().get(0);
        assertThat(offer.get("km").asInt()).isEqualTo(27);
        assertThat(offer.get("price").asInt()).isEqualTo(800 + 22 * 25);

        long tow = askForTow(customer, vehicle, home, null).ok().id();
        assertThat(booking(customer, tow).get("quotedPrice").asInt()).isEqualTo(offer.get("price").asInt());
        assertThat(booking(customer, tow).get("tow").get("ready").asBoolean()).isTrue();
        job(tow, "accept").ok();
        assertThat(latestNotification(customer)).contains("takes your vehicle to My house");
        loadVehicle(tow).ok();
        complete(tow, driver).ok();

        // nobody to repair it there: just the tow, and the vehicle can be booked again
        assertThat(call("GET", "/api/bookings/my", customer, null).body()).hasSize(1);
        askForTow(customer, vehicle, null, null).ok();
    }

    @Test
    void theDriverCanTypeAGarageThatIsNotInTheApp() throws Exception {
        long tow = towWithDriverThere();
        call("PUT", "/api/tows/" + tow + "/destination", driver, Map.of("place", Map.of("name", "Sharma Motors", "latitude", lat + TEN_KM, "longitude", lng))).ok();
        loadVehicle(tow).refused(409, "customer hasn't agreed to Sharma Motors");
        agree(tow).ok();
        loadVehicle(tow).ok();

        long another = askForTow(customer, vehicle(customer, hatchback), null, null).ok().id();
        call("PUT", "/api/tows/" + another + "/destination", customer, Map.of("place", Map.of("name", "Far away", "latitude", lat > 0 ? lat - 20 : lat + 20, "longitude", lng)))
                .refused(400, "more than 500 km");
        call("PUT", "/api/tows/" + another + "/destination", customer, Map.of()).refused(400, "Pick a garage");
    }

    // ------------------------------------------------------------------ "can't be fixed here"

    @Test
    void aTechnicianWhoCannotFixItHandsOverToATowTruck() throws Exception {
        long repair = call("POST", "/api/bookings/place", customer, Map.of("garageId", sender, "faultTypeId", flatTyre, "vehicleId", vehicle,
                "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Highway km 12", "serviceLatitude", lat, "serviceLongitude", lng)).ok().id();
        String technician = technicianOf(repair).equals(nameOf(driver)) ? driver : mechanic;
        call("PATCH", "/api/jobs/" + repair + "/needs-tow", technician, null).refused(409, "you have started");
        call("PATCH", "/api/jobs/" + repair + "/accept", technician, null).ok();
        call("PATCH", "/api/jobs/" + repair + "/needs-tow", technician.equals(driver) ? mechanic : driver, null).refused(403, "not assigned to you");
        askForTow(customer, vehicle, null, null).refused(409, "already has an active booking");

        call("PATCH", "/api/jobs/" + repair + "/needs-tow", technician, null).ok();
        JsonNode b = booking(customer, repair);
        assertThat(b.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(b.get("needsTow").asBoolean()).isTrue();
        assertThat(latestNotification(customer)).contains("needs towing").contains("nothing to pay");
        assertThat(call("GET", "/api/garage-members/me", technician, null).body().get("activeJobs").asInt()).as("free for the next job").isZero();

        long tow = askForTow(customer, vehicle, null, flatTyre).ok().id();
        assertThat(booking(customer, tow).get("faultType").get("name").asText()).as("the driver knows what's wrong").isEqualTo("FLAT_TYRE");
        call("PATCH", "/api/jobs/" + tow + "/accept", driver, null).ok();
        call("PATCH", "/api/jobs/" + tow + "/needs-tow", driver, null).refused(409, "roadside job");
    }

    @Test
    void workshopJobsCannotBeBookedForTheRoadside() throws Exception {
        call("POST", "/api/bookings/place", customer, Map.of("garageId", repairer, "faultTypeId", gearbox, "vehicleId", vehicle,
                "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Highway km 12")).refused(400, "Ask for towing");
    }

    // ------------------------------------------------------------------ who gets the job

    @Test
    void onlyTowDriversTowOneVehicleAtATimeAndOthersWaitTheirTurn() throws Exception {
        long first = askForTow(customer, vehicle, null, null).ok().id();
        assertThat(offers().get(0).get("driverFree").asBoolean()).as("the only driver is busy").isFalse();

        String second = account("ROLE_USER");
        long waiting = askForTow(second, vehicle(second, hatchback), null, null).ok().id();
        assertThat(booking(second, waiting).get("status").asText()).isEqualTo("UNASSIGNED");
        call("PATCH", "/api/bookings/" + waiting + "/assign?technicianId=" + mechanicMember, senderOwner, null).refused(409, "isn't a tow driver");
        call("PATCH", "/api/bookings/" + waiting + "/assign?technicianId=" + driverMember, senderOwner, null).refused(409, "out with the tow truck");

        // repairs go to the mechanic only, and the waiting tow doesn't hold them up
        for (int i = 0; i < 3; i++) {
            String c = account("ROLE_USER");
            long repair = repairAt(c);
            assertThat(booking(c, repair).get("technicianName").asText()).isEqualTo(nameOf(mechanic));
        }
        String c = account("ROLE_USER");
        long queuedRepair = repairAt(c);
        assertThat(booking(c, queuedRepair).get("status").asText()).as("the mechanic is full, the driver is towing").isEqualTo("UNASSIGNED");

        // the driver is free again: the tow goes first, the repair keeps waiting
        call("PATCH", "/api/bookings/" + first + "/cancel", customer, null).ok();
        assertThat(booking(second, waiting).get("status").asText()).isEqualTo("ASSIGNED");
        assertThat(booking(c, queuedRepair).get("status").asText()).isEqualTo("UNASSIGNED");

        // a second tow driver
        long third = askForTow(customer, vehicle, null, null).ok().id();
        assertThat(booking(customer, third).get("status").asText()).isEqualTo("UNASSIGNED");
        String newDriver = account("ROLE_GARAGE_MEMBER");
        long newMember = join(newDriver, sender, senderOwner);
        assertThat(booking(c, queuedRepair).get("status").asText()).as("a waiting tow doesn't block the repair").isEqualTo("ASSIGNED");
        call("PATCH", "/api/garage-members/" + newMember + "/tow-driver?canTow=true", senderOwner, null).ok();
        assertThat(technicianOf(third)).isEqualTo(nameOf(newDriver));
    }

    private long repairAt(String who) throws Exception {
        return call("POST", "/api/bookings/place", who, Map.of("garageId", sender, "faultTypeId", flatTyre, "vehicleId", vehicle(who, hatchback),
                "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Highway km 12", "serviceLatitude", lat, "serviceLongitude", lng)).ok().id();
    }

    @Test
    void aDriverWithAFullListIsNotShownAsFree() throws Exception {
        call("PATCH", "/api/garage-members/me/availability?available=false", mechanic, null).ok();
        for (int i = 0; i < 3; i++) repairAt(account("ROLE_USER"));
        assertThat(offers().get(0).get("driverFree").asBoolean()).as("three jobs already").isFalse();
        long tow = askForTow(customer, vehicle, null, null).ok().id();
        assertThat(booking(customer, tow).get("status").asText()).isEqualTo("UNASSIGNED");
    }

    @Test
    void aTowCannotBeBookedForLaterOrForNowhere() throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("garageId", sender, "vehicleId", vehicle, "appointmentDate", LocalDate.now().plusDays(2).toString(),
                "serviceAddress", "Highway km 12", "serviceLatitude", lat, "serviceLongitude", lng));
        call("POST", "/api/tows", customer, body).refused(400, "comes right away");
        body.put("appointmentDate", LocalDate.now().toString());
        body.put("serviceLatitude", "NaN");
        assertThat(call("POST", "/api/tows", customer, body).status()).isEqualTo(400);
        body.put("serviceLatitude", lat);
        body.put("destination", Map.of("name", "Nowhere", "latitude", "NaN", "longitude", lng));
        assertThat(call("POST", "/api/tows", customer, body).status()).isEqualTo(400);
        assertThat(call("GET", "/api/bookings/my", customer, null).body()).isEmpty();
    }

    @Test
    void towsDoNotUseUpTheDailyLimit() throws Exception {
        var g = garageRepo.findById(sender).orElseThrow();
        g.setDailyCapacity(1);
        garageRepo.save(g);
        askForTow(customer, vehicle, null, null).ok();
        assertThat(call("GET", "/api/bookings/garage/" + sender + "/summary", senderOwner, null).body().get("today").asInt()).isZero();
        String c = account("ROLE_USER");
        repairAt(c);
        askForTow(c, vehicle(c, hatchback), null, null).ok(); // full for repairs, but the truck can still go out
    }

    @Test
    void aGarageOffersTowingOnlyWithAPriceAndADriver() throws Exception {
        assertThat(call("GET", "/api/tows/nearby?lat=" + lat + "&lng=" + lng + "&vehicleTypeId=" + bike, customer, null).body()).as("no price for bikes").isEmpty();
        long bikeId = vehicle(customer, bike);
        askForTow(customer, bikeId, null, null).refused(404, "doesn't tow this type");

        call("PATCH", "/api/garage-members/" + driverMember + "/tow-driver?canTow=false", senderOwner, null).ok();
        assertThat(offers()).as("no driver").isEmpty();
        call("PATCH", "/api/garage-members/" + driverMember + "/tow-driver?canTow=true", senderOwner, null).ok();
        assertThat(offers()).hasSize(1);

        call("PATCH", "/api/garage-members/me/availability?available=false", driver, null).ok();
        assertThat(offers().get(0).get("driverFree").asBoolean()).as("offline").isFalse();

        towPrice(sender, senderOwner, hatchback, 900, 10, 30);
        assertThat(offers().get(0).get("basePrice").asInt()).isEqualTo(900);
        assertThat(call("GET", "/api/garages/" + sender + "/tow-prices", senderOwner, null).body()).hasSize(1);
        call("DELETE", "/api/garages/" + sender + "/tow-prices/" + hatchback, senderOwner, null).ok();
        assertThat(offers()).isEmpty();
    }

    // ------------------------------------------------------------------ who may do and see what

    @Test
    void strangersCannotTouchOrReadATow() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        String stranger = account("ROLE_USER");
        int p = proposal(tow);
        call("GET", "/api/tows/" + tow + "/garages", stranger, null).refused(403, "Only the customer");
        call("GET", "/api/tows/" + tow + "/garages", mechanic, null).refused(403, "Only the customer");
        call("PUT", "/api/tows/" + tow + "/destination", stranger, Map.of("garageId", sender)).refused(403, "Only the customer");
        call("PATCH", "/api/tows/" + tow + "/agree?proposal=" + p, stranger, null).refused(403, "isn't your booking");
        call("PATCH", "/api/tows/" + tow + "/garage-answer?accept=true&proposal=" + p, senderOwner, null).refused(403, "isn't coming to your garage");
        call("PATCH", "/api/tows/" + tow + "/load", mechanic, null).refused(403, "not assigned to you");
        call("GET", "/api/tows/incoming?garageId=" + repairer, senderOwner, null).refused(403, "do not own");
        call("PUT", "/api/garages/" + repairer + "/tow-prices", senderOwner, Map.of("vehicleTypeId", hatchback, "basePrice", 1, "includedKm", 0, "perKm", 0)).refused(403, "do not own");
        call("DELETE", "/api/garages/" + sender + "/tow-prices/" + hatchback, repairerOwner, null).refused(403, "do not own");
        call("PATCH", "/api/garage-members/" + driverMember + "/tow-driver?canTow=false", repairerOwner, null).refused(403, "do not own");
        assertThat(call("PATCH", "/api/garage-members/" + mechanicMember + "/tow-driver?canTow=true", mechanic, null).status()).isEqualTo(403);
    }

    @Test
    void personalDetailsStayWithThoseWhoNeedThem() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        JsonNode profile = call("GET", "/api/users/me", customer, null).body();
        String customerPhone = profile.path("phone").asText();
        assertThat(customerPhone).startsWith("+91");

        // the other garage learns about the vehicle and the driver, not the customer
        String seenByGarage = incoming().toString();
        assertThat(seenByGarage).contains("Swift").contains("GEARBOX_PROBLEM").contains(nameOf(driver))
                .doesNotContain(customerPhone).doesNotContain(profile.get("username").asText()).doesNotContain("Highway km 12");

        // the driver can call that garage; the customer isn't given the owner's private number
        JsonNode asDriver = call("GET", "/api/jobs/assigned", driver, null).body().get(0);
        assertThat(asDriver.get("tow").get("garagePhone").asText()).isEqualTo(call("GET", "/api/users/me", repairerOwner, null).body().get("phone").asText());
        assertThat(booking(customer, tow).get("tow").get("garagePhone").isNull()).isTrue();

        // only the customer has the completion code
        String code = booking(customer, tow).get("completionCode").asText();
        assertThat(code).hasSize(4);
        assertThat(asDriver.path("completionCode").isNull()).isTrue();
        assertThat(suggest(tow, repairer).body().toString()).doesNotContain("\"" + code + "\"");
    }

    // ------------------------------------------------------------------ cancelling and odd cases

    @Test
    void cancellingWorksUntilTheVehicleIsOnTheTruck() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        call("PATCH", "/api/bookings/" + tow + "/cancel", customer, null).ok();
        assertThat(latestNotification(repairerOwner)).contains("isn't coming").contains("cancelled");
        assertThat(incoming()).isEmpty();
        suggest(tow, sender).refused(409, "already cancelled");
        assertThat(call("GET", "/api/garage-members/me", driver, null).body().get("activeJobs").asInt()).isZero();

        long next = towWithDriverThere();
        suggest(next, sender).ok();
        agree(next).ok();
        loadVehicle(next).ok();
        loadVehicle(next).refused(409, "already on the truck");
        suggest(next, repairer).refused(409, "already on the truck");
        call("PATCH", "/api/bookings/" + next + "/cancel", customer, null).refused(409, "Call the driver");
        call("PATCH", "/api/bookings/" + next + "/cancel", senderOwner, null).refused(409, "Call the driver");
        assertThat(bookingService.cancelByAdmin(next).getStatus().name()).as("support can always step in").isEqualTo("CANCELLED");
    }

    @Test
    void aSuspendedGarageCannotBeSuggested() throws Exception {
        long tow = towWithDriverThere();
        var g = garageRepo.findById(repairer).orElseThrow();
        g.setSuspended(true);
        garageRepo.save(g);
        assertThat(options(tow, driver)).hasSize(1);
        suggest(tow, repairer).refused(409, "isn't taking vehicles");
    }

    @Test
    void nobodyKnowingWhatIsWrongDoesNotStopATow() throws Exception {
        long tow = towWithDriverThere();
        call("PUT", "/api/tows/" + tow + "/destination", customer, Map.of("garageId", repairer)).ok();
        assertThat(latestNotification(repairerOwner)).contains("problem not known yet");
        answer(tow, true).ok();
        loadVehicle(tow).ok();
        complete(tow, driver).ok();
        JsonNode repair = call("GET", "/api/bookings/my", customer, null).body().get(0);
        assertThat(repair.get("atGarage").asBoolean()).isTrue();
        assertThat(repair.get("faultType").isNull()).isTrue();
        assertThat(repair.get("quotedPrice").isNull()).as("priced after they've looked at it").isTrue();
        call("PATCH", "/api/jobs/" + repair.get("id").asLong() + "/accept", repairerMechanic, null).ok();
        assertThat(latestNotification(customer)).contains("started working on your repair");
    }

    @Test
    void aVeryLongGarageNameDoesNotBreakTheTow() throws Exception {
        var g = garageRepo.findById(repairer).orElseThrow();
        g.setName("Very long name ".repeat(16));
        garageRepo.save(g);
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        assertThat(latestNotification(customer)).hasSize(255).endsWith("…");
    }

    @Test
    void tappingTwiceDoesNoHarm() throws Exception {
        long tow = towWithDriverThere();
        suggest(tow, repairer).ok();
        int p = proposal(tow);
        for (int i = 0; i < 2; i++) {
            call("PATCH", "/api/tows/" + tow + "/agree?proposal=" + p, customer, null).ok();
            call("PATCH", "/api/tows/" + tow + "/garage-answer?accept=true&proposal=" + p, repairerOwner, null).ok();
        }
        assertThat(booking(customer, tow).get("tow").get("ready").asBoolean()).isTrue();
    }

    @Test
    void theListedPriceCoversTheFirstKilometres() {
        assertThat(Tow.priceFor(800, 5, 25, 3)).isEqualTo(800);
        assertThat(Tow.priceFor(800, 5, 25, 5)).isEqualTo(800);
        assertThat(Tow.priceFor(800, 5, 25, 6)).isEqualTo(825);
        assertThat(Tow.priceFor(800, 0, 12.5, 3)).isEqualTo(838);
    }
}
