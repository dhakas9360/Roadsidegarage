package com.example.Garage;

import com.example.Garage.security.JwtUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Things a stranger with a free account might try: forging a login, collecting people's details, sneaking onto a team. */
@SpringBootTest(properties = {"app.admin.username=realadmin", "app.admin.password=" + SecurityGapsTest.PW,
        "spring.datasource.url=jdbc:h2:mem:security;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class SecurityGapsTest {

    static final String PW = "local-test-only";
    private static final String LIVE_DB = "jdbc:postgresql://example/db";
    private static final String OLD_PUBLIC_KEY = "ThisIsASecretKeyForJwtDontUseInProductionChangeMe123456";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private record Resp(int status, JsonNode body, String text) {}

    private Resp call(MockHttpServletRequestBuilder req, String token, Object body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var r = mvc.perform(req).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        JsonNode node = null;
        try { if (!text.isBlank()) node = json.readTree(text); } catch (Exception ignored) { }
        return new Resp(r.getStatus(), node, text);
    }

    private String account(String role) throws Exception {
        String name = "sg" + UUID.randomUUID().toString().substring(0, 8);
        call(post("/auth/register"), null, Map.of("username", name, "email", name + "@test.dev", "password", PW,
                "phone", "+919811117777", "roles", new String[]{role}));
        return call(post("/auth/login"), null, Map.of("username", name, "password", PW)).body().get("token").asText();
    }

    private class Shop {
        final String owner = account("ROLE_GARAGE_OWNER"), customer = account("ROLE_USER");
        final long fault = call(get("/api/fault-types"), owner, null).body().get(0).get("id").asLong();
        final long type = call(get("/api/vehicle-types"), owner, null).body().get(0).get("id").asLong();
        final long id = call(post("/api/garages"), owner, Map.of("name", "Safe " + UUID.randomUUID(), "address", "Road", "latitude", 27.6,
                "longitude", 75.1, "dailyCapacity", 20)).body().get("id").asLong();

        Shop() throws Exception {
            call(post("/api/garages/" + id + "/prices"), owner, Map.of("faultTypeId", fault, "vehicleTypeId", type, "price", 300));
        }

        JsonNode book() throws Exception {
            long vehicle = call(post("/api/vehicles"), customer, Map.of("vehicleTypeId", type)).body().get("id").asLong();
            Resp r = call(post("/api/bookings/place"), customer, Map.of("garageId", id, "faultTypeId", fault, "vehicleId", vehicle,
                    "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Secret lane 5", "serviceLatitude", 27.6, "serviceLongitude", 75.1));
            assertThat(r.status()).isEqualTo(200);
            return r.body();
        }

        /** a stranger asks to join; returns the request's id */
        long request(String technician) throws Exception {
            Resp r = call(post("/api/garage-members/join"), technician, Map.of("garageId", id));
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.body().get("approved").asBoolean()).isFalse();
            return r.body().get("id").asLong();
        }

        String notifications(String token) throws Exception { return call(get("/api/notifications"), token, null).text(); }
    }

    // ------------------------------------------------------------------ forged logins

    @Test
    void withARealDatabaseTheAppNeedsItsOwnLoginKey() {
        for (String bad : new String[]{"", "   ", null, OLD_PUBLIC_KEY, " " + OLD_PUBLIC_KEY + " ", "too-short"}) {
            assertThatThrownBy(() -> new JwtUtils(bad, 1000, LIVE_DB)).as("key: " + bad)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
        }
        // the public key isn't accepted locally either, and the message never repeats the key
        assertThatThrownBy(() -> new JwtUtils(OLD_PUBLIC_KEY, 1000, "jdbc:h2:mem:x")).hasMessageNotContaining(OLD_PUBLIC_KEY);

        JwtUtils own = new JwtUtils("k".repeat(48), 60_000, LIVE_DB);
        assertThat(own.getUsernameFromJwtToken(own.generateJwtToken("asha", List.of()))).isEqualTo("asha");
        // without a key, local runs each get a different random one
        String token = new JwtUtils("", 60_000, "jdbc:h2:mem:x").generateJwtToken("asha", List.of());
        assertThat(new JwtUtils("", 60_000, "jdbc:h2:mem:x").validateJwtToken(token)).isFalse();
    }

    @Test
    void anAdminLoginForgedWithTheOldPublicKeyIsRefused() throws Exception {
        String forged = Jwts.builder().setSubject("realadmin").claim("roles", List.of("ROLE_ADMIN"))
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(OLD_PUBLIC_KEY.getBytes(StandardCharsets.UTF_8))).compact();
        assertThat(call(get("/api/admin/users"), forged, null).status()).isEqualTo(401);
        String real = call(post("/auth/login"), null, Map.of("username", "realadmin", "password", PW)).body().get("token").asText();
        assertThat(call(get("/api/admin/users"), real, null).status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ collecting people's details

    @Test
    void nobodyCanListEveryUser() throws Exception {
        for (String role : List.of("ROLE_GARAGE_OWNER", "ROLE_USER", "ROLE_GARAGE_MEMBER")) {
            Resp r = call(get("/api/users"), account(role), null);
            assertThat(r.status()).isIn(404, 405);
            assertThat(r.text()).doesNotContain("@test.dev");
        }
        assertThat(call(get("/api/users/me"), account("ROLE_USER"), null).status()).isEqualTo(200);
    }

    @Test
    void aTeamIsOnlyVisibleToItsOwner() throws Exception {
        Shop shop = new Shop();
        String technician = account("ROLE_GARAGE_MEMBER");
        long member = shop.request(technician);
        call(patch("/api/garage-members/" + member + "/approve"), shop.owner, null);

        String path = "/api/garage-members/garage/" + shop.id;
        assertThat(call(get(path), shop.owner, null).text()).contains("+919811117777");
        for (String stranger : List.of(account("ROLE_GARAGE_OWNER"), account("ROLE_GARAGE_MEMBER"), account("ROLE_USER"), technician)) {
            Resp r = call(get(path), stranger, null);
            assertThat(r.status()).isEqualTo(403);
            assertThat(r.text()).doesNotContain("+9198");
        }
    }

    @Test
    void aTechniciansPositionIsOnlySharedDuringTheTrip() throws Exception {
        Shop shop = new Shop();
        String technician = account("ROLE_GARAGE_MEMBER");
        call(patch("/api/garage-members/" + shop.request(technician) + "/approve"), shop.owner, null);
        long booking = shop.book().get("id").asLong();
        call(patch("/api/jobs/" + booking + "/depart"), technician, null);
        assertThat(call(put("/api/jobs/location"), technician, Map.of("latitude", 27.6123, "longitude", 75.1234)).status()).isEqualTo(200);

        // live tracking still works for the customer ...
        assertThat(call(get("/api/bookings/" + booking + "/tracking"), shop.customer, null).body().get("technicianLatitude").asDouble()).isEqualTo(27.6123);
        // ... but the position isn't attached to bookings or team lists, where it would stay after the job
        assertThat(call(get("/api/bookings/my"), shop.customer, null).text()).contains("assignedMember").doesNotContain("27.6123");
        assertThat(call(get("/api/bookings/garage/" + shop.id), shop.owner, null).text()).doesNotContain("27.6123");
        assertThat(call(get("/api/garage-members/garage/" + shop.id), shop.owner, null).text()).doesNotContain("27.6123");
    }

    // ------------------------------------------------------------------ sneaking onto a team

    @Test
    void aStrangerWhoAsksToJoinGetsNoJobsUntilApproved() throws Exception {
        Shop shop = new Shop();
        String stranger = account("ROLE_GARAGE_MEMBER");
        long request = shop.request(stranger);
        assertThat(shop.notifications(shop.owner)).contains("asked to join");

        JsonNode booking = shop.book();
        assertThat(booking.get("status").asText()).isEqualTo("UNASSIGNED");
        // going offline and online again, which normally picks up waiting bookings, doesn't help
        call(patch("/api/garage-members/me/availability?available=false"), stranger, null);
        call(patch("/api/garage-members/me/availability?available=true"), stranger, null);
        assertThat(call(get("/api/jobs/assigned"), stranger, null).text()).isEqualTo("[]");
        assertThat(shop.notifications(stranger)).doesNotContain("Secret lane");
        // the owner can't hand them the job by mistake either
        assertThat(call(patch("/api/bookings/" + booking.get("id").asLong() + "/assign?technicianId=" + request), shop.owner, null).status()).isEqualTo(409);

        // approving gives them the waiting booking straight away
        Resp ok = call(patch("/api/garage-members/" + request + "/approve"), shop.owner, null);
        assertThat(ok.body().get("approved").asBoolean()).isTrue();
        assertThat(ok.body().get("activeJobs").asInt()).isEqualTo(1);
        assertThat(call(get("/api/jobs/assigned"), stranger, null).text()).contains("Secret lane 5");
        assertThat(shop.notifications(stranger)).contains("You're on the team");
        // a second tap changes nothing
        assertThat(call(patch("/api/garage-members/" + request + "/approve"), shop.owner, null).body().get("activeJobs").asInt()).isEqualTo(1);
    }

    @Test
    void onlyTheGaragesOwnerCanAnswerARequest() throws Exception {
        Shop shop = new Shop();
        String stranger = account("ROLE_GARAGE_MEMBER");
        long request = shop.request(stranger);
        for (String other : List.of(account("ROLE_GARAGE_OWNER"), stranger, account("ROLE_USER"))) {
            assertThat(call(patch("/api/garage-members/" + request + "/approve"), other, null).status()).isEqualTo(403);
            assertThat(call(delete("/api/garage-members/" + request), other, null).status()).isEqualTo(403);
        }
        assertThat(call(patch("/api/garage-members/999999/approve"), shop.owner, null).status()).isEqualTo(404);
        assertThat(call(get("/api/garage-members/me"), stranger, null).body().get("approved").asBoolean()).isFalse();
    }

    @Test
    void aRequestCanBeDeclinedOrTakenBackButAnApprovedTechnicianStays() throws Exception {
        Shop shop = new Shop(), second = new Shop();
        String technician = account("ROLE_GARAGE_MEMBER");
        assertThat(call(delete("/api/garage-members/" + shop.request(technician)), shop.owner, null).status()).isEqualTo(204);
        assertThat(call(get("/api/garage-members/me"), technician, null).status()).isEqualTo(404);
        assertThat(shop.notifications(technician)).contains("didn't accept");

        second.request(technician); // free to ask elsewhere, but one garage at a time
        assertThat(call(post("/api/garage-members/join"), technician, Map.of("garageId", shop.id)).status()).isEqualTo(400);
        assertThat(call(delete("/api/garage-members/me"), technician, null).status()).isEqualTo(204);

        long member = shop.request(technician);
        call(patch("/api/garage-members/" + member + "/approve"), shop.owner, null);
        assertThat(call(delete("/api/garage-members/me"), technician, null).status()).isEqualTo(409);
        assertThat(call(delete("/api/garage-members/" + member), shop.owner, null).status()).isEqualTo(409);
    }

    @Test
    void someoneTheOwnerAddsNeedsNoFurtherApproval() throws Exception {
        Shop shop = new Shop();
        String technician = account("ROLE_GARAGE_MEMBER");
        long userId = call(get("/api/users/me"), technician, null).body().get("id").asLong();
        assertThat(call(post("/api/garage-members"), shop.owner, Map.of("garageId", shop.id, "userId", userId)).body().get("approved").asBoolean()).isTrue();
        assertThat(shop.book().get("status").asText()).isEqualTo("ASSIGNED");
    }
}
