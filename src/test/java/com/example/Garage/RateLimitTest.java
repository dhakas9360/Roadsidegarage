package com.example.Garage;

import com.example.Garage.ratelimit.RateLimitProperties;
import com.example.Garage.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Rate limits, switched on with small numbers (the rest of the suite runs with them off, see pom.xml). */
@SpringBootTest(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.login-failures.capacity=5", "app.rate-limit.login-failures.period-seconds=600",
        "app.rate-limit.login-ip.capacity=40", "app.rate-limit.login-ip.period-seconds=3600",
        "app.rate-limit.register.capacity=3", "app.rate-limit.register.period-seconds=3600",
        "app.rate-limit.ai.capacity=2", "app.rate-limit.ai.period-seconds=3600",
        "app.rate-limit.booking.capacity=4", "app.rate-limit.booking.period-seconds=3600",
        "app.rate-limit.api.capacity=50", "app.rate-limit.api.period-seconds=3600"})
@AutoConfigureMockMvc
class RateLimitTest {

    private static final String PW = "t-" + UUID.randomUUID();
    private static final AtomicInteger IP = new AtomicInteger(1);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static String newIp() {
        int n = IP.incrementAndGet();
        return "10.9." + (n / 250) + "." + (n % 250);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder req, String ip, String token, Object body) throws Exception {
        req.header("X-Forwarded-For", ip);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpServletResponse register(String name, String ip) throws Exception {
        return call(post("/auth/register"), ip, null, Map.of("username", name, "email", name + "@test.dev",
                "password", PW, "phone", "+919811114444", "roles", new String[]{"ROLE_USER"}));
    }

    private MockHttpServletResponse login(String name, String password, String ip) throws Exception {
        return call(post("/auth/login"), ip, null, Map.of("username", name, "password", password));
    }

    private String newUser() throws Exception {
        String name = "rl" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(register(name, newIp()).getStatus()).isEqualTo(200);
        return name;
    }

    private String token(String name) throws Exception {
        return json.readTree(login(name, PW, newIp()).getContentAsString()).get("token").asText();
    }

    private void assertLimited(MockHttpServletResponse r, String text) throws Exception {
        assertThat(r.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(r.getHeader("Retry-After"))).isPositive();
        assertThat(json.readTree(r.getContentAsString()).get("error").asText()).contains(text);
    }

    @Test
    void passwordGuessingIsStoppedPerAccountFromAnyAddress() throws Exception {
        String victim = newUser();
        for (int i = 0; i < 5; i++) assertThat(login(victim, "wrong" + i, newIp()).getStatus()).isEqualTo(401);

        // a new address, different upper/lower case, or even the right password doesn't get around it
        assertLimited(login(victim, "wrong", newIp()), "Too many wrong passwords");
        assertLimited(login(victim.toUpperCase(), "wrong", newIp()), "Too many wrong passwords");
        assertLimited(login(victim, PW, newIp()), "Too many wrong passwords");

        // other accounts are not affected
        assertThat(login(newUser(), PW, newIp()).getStatus()).isEqualTo(200);
    }

    @Test
    void guessesSentAtTheSameMomentDontSlipThrough() throws Exception {
        String victim = newUser();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String ip = newIp();
            results.add(pool.submit(() -> { go.await(); return login(victim, "wrong", ip).getStatus(); }));
        }
        go.countDown();
        int checked = 0;
        for (Future<Integer> f : results) if (f.get() == 401) checked++;
        pool.shutdown();
        assertThat(checked).as("passwords actually checked").isEqualTo(5);
    }

    @Test
    void correctLoginsNeverUseUpTriesAndClearEarlierMistakes() throws Exception {
        String name = newUser();
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) assertThat(login(name, "typo", newIp()).getStatus()).isEqualTo(401);
            assertThat(login(name, PW, newIp()).getStatus()).isEqualTo(200);
        }
        for (int i = 0; i < 10; i++) assertThat(login(name, PW, newIp()).getStatus()).isEqualTo(200);
    }

    @Test
    void oneAddressCannotTryManyAccounts() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 40; i++) assertThat(login("nobody" + i, "x", ip).getStatus()).isEqualTo(401);
        assertLimited(login("nobody-more", "x", ip), "from this network");
        assertThat(login("nobody-more", "x", newIp()).getStatus()).isEqualTo(401);
    }

    @Test
    void signUpSpamIsLimitedPerAddress() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 3; i++) assertThat(register("sp" + UUID.randomUUID(), ip).getStatus()).isEqualTo(200);
        assertLimited(register("sp" + UUID.randomUUID(), ip), "Too many new accounts");
        assertThat(register("sp" + UUID.randomUUID(), newIp()).getStatus()).isEqualTo(200);
    }

    @Test
    void bookingAndAiHaveTheirOwnSmallerLimitsPerUser() throws Exception {
        String a = token(newUser()), b = token(newUser());
        Map<String, Object> booking = Map.of("garageId", 999999, "faultTypeId", 1, "vehicleId", 999999, "appointmentDate", "2030-01-01");
        for (int i = 0; i < 4; i++) assertThat(call(post("/api/bookings/place"), newIp(), a, booking).getStatus()).isNotEqualTo(429);
        assertLimited(call(post("/api/bookings/place"), newIp(), a, booking), "placing bookings too quickly");
        assertThat(call(post("/api/bookings/place"), newIp(), b, booking).getStatus()).isNotEqualTo(429);

        // an empty description is rejected before any OpenAI call, but still counts
        Map<String, Object> ai = Map.of("description", "");
        for (int i = 0; i < 2; i++) assertThat(call(post("/api/ai/classify-fault"), newIp(), a, ai).getStatus()).isNotEqualTo(429);
        assertLimited(call(post("/api/ai/classify-fault"), newIp(), a, ai), "AI suggestion");

        // the rest of the app keeps working for them
        assertThat(call(get("/api/bookings/my"), newIp(), a, null).getStatus()).isEqualTo(200);
    }

    @Test
    void floodsAreCountedPerUserEvenOnASharedNetwork() throws Exception {
        String shared = newIp();
        String a = token(newUser()), b = token(newUser());
        for (int i = 0; i < 50; i++) assertThat(call(get("/api/fault-types"), shared, a, null).getStatus()).isEqualTo(200);
        assertLimited(call(get("/api/fault-types"), shared, a, null), "too quickly");
        assertThat(call(get("/api/fault-types"), shared, b, null).getStatus()).isEqualTo(200);
        // the page itself is never limited
        assertThat(call(get("/index.html"), shared, null, null).getStatus()).isEqualTo(200);
    }

    @Test
    void triesComeBackOverTime() throws Exception {
        RateLimiter limiter = new RateLimiter();
        var rule = new RateLimitProperties.Rule(2, 1); // 2 per second
        assertThat(limiter.tryAcquire("k", rule)).isZero();
        assertThat(limiter.tryAcquire("k", rule)).isZero();
        assertThat(limiter.tryAcquire("k", rule)).isEqualTo(1);
        Thread.sleep(700);
        assertThat(limiter.tryAcquire("k", rule)).isZero();
    }
}
