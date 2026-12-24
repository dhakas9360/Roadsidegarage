package com.example.Garage;

import com.example.Garage.Repository.FaultTypeRepo;
import com.example.Garage.exception.AiUnavailableException;
import com.example.Garage.service.AiProperties;
import com.example.Garage.service.FaultClassificationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The AI fault suggestion against a fake provider on this computer: no key, no internet, no quota used. */
@SpringBootTest
@AutoConfigureMockMvc
class AiSuggestionTest {

    private static final String FAKE_KEY = "fake-" + UUID.randomUUID();
    private static final String PW = "t-" + UUID.randomUUID();

    private static HttpServer provider;
    // what the fake provider does next, and what it last received
    private static volatile int status;
    private static volatile String reply;
    private static volatile long delayMs;
    private static volatile String path, authorization, received;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired FaultTypeRepo faultTypeRepo;

    @DynamicPropertySource
    static void useFakeProvider(DynamicPropertyRegistry registry) throws IOException {
        provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        provider.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        provider.createContext("/", ex -> {
            path = ex.getRequestURI().getPath();
            authorization = ex.getRequestHeaders().getFirst("Authorization");
            received = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        provider.start();
        registry.add("ai.base-url", () -> "http://127.0.0.1:" + provider.getAddress().getPort() + "/openai/v1");
        registry.add("ai.api-key", () -> FAKE_KEY);
        registry.add("ai.model", () -> "test-model");
        registry.add("ai.timeout-seconds", () -> 1);
    }

    @AfterAll
    static void stop() {
        provider.stop(0);
    }

    @BeforeEach
    void healthyProvider() throws Exception {
        delayMs = 0;
        answer("FLAT_TYRE", "HIGH", "Sounds like a puncture.");
    }

    private void answer(String fault, String urgency, String explanation) throws Exception {
        status = 200;
        reply = json.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("role", "assistant", "content",
                json.writeValueAsString(Map.of("faultType", fault, "urgency", urgency, "explanation", explanation)))))));
    }

    private String customer(String name) throws Exception {
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                "username", name, "email", name + "@test.dev", "password", PW, "phone", "+919811115555", "roles", new String[]{"ROLE_USER"}))));
        return json.readTree(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", name, "password", PW)))).andReturn().getResponse().getContentAsString()).get("token").asText();
    }

    private MockHttpServletResponse suggest(String token, String description) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/ai/classify-fault").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("description", description)))).andReturn().getResponse();
        r.setCharacterEncoding("UTF-8");
        return r;
    }

    private static String newName() {
        return "ai" + UUID.randomUUID().toString().substring(0, 8);
    }

    private void assertPickYourself(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).isEqualTo(503);
        assertThat(json.readTree(r.getContentAsString()).get("error").asText())
                .contains("pick the problem from the list").doesNotContain(FAKE_KEY).doesNotContain("127.0.0.1");
    }

    @Test
    void suggestsAFaultAndSendsOnlyTheDescription() throws Exception {
        String name = newName();
        MockHttpServletResponse r = suggest(customer(name), "गाड़ी का tyre baith gaya hai");

        assertThat(r.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(r.getContentAsString());
        assertThat(body.get("faultTypeName").asText()).isEqualTo("FLAT_TYRE");
        assertThat(body.get("faultTypeId").asLong()).isEqualTo(faultTypeRepo.findByName("FLAT_TYRE").orElseThrow().getId());
        assertThat(body.get("urgency").asText()).isEqualTo("HIGH");

        assertThat(path).isEqualTo("/openai/v1/chat/completions");
        assertThat(authorization).isEqualTo("Bearer " + FAKE_KEY);
        JsonNode sent = json.readTree(received);
        assertThat(sent.get("model").asText()).isEqualTo("test-model");
        assertThat(sent.at("/response_format/json_schema/strict").asBoolean()).isTrue();
        List<String> allowed = new ArrayList<>();
        sent.at("/response_format/json_schema/schema/properties/faultType/enum").forEach(n -> allowed.add(n.asText()));
        assertThat(allowed).containsExactlyInAnyOrderElementsOf(faultTypeRepo.findAll().stream().map(f -> f.getName()).toList());
        assertThat(sent.at("/messages/1/content").asText()).contains("गाड़ी का tyre baith gaya hai");
        assertThat(received).doesNotContain(name).doesNotContain("+919811115555");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404, 429, 500, 503})
    void providerErrorsBecomeAFriendlyMessage(int providerStatus) throws Exception {
        status = providerStatus;
        reply = "{\"error\":{\"message\":\"details for developers\"}}";
        MockHttpServletResponse r = suggest(customer(newName()), "car won't start");
        assertPickYourself(r);
        assertThat(r.getContentAsString()).doesNotContain("details for developers");
    }

    @Test
    void aSlowProviderIsGivenUpOn() throws Exception {
        String token = customer(newName());
        delayMs = 4000;
        long start = System.nanoTime();
        assertPickYourself(suggest(token, "car won't start"));
        assertThat((System.nanoTime() - start) / 1_000_000).as("ms waited").isBetween(900L, 3000L);
    }

    @Test
    void nonsenseAnswersAreNotPassedOn() throws Exception {
        String token = customer(newName());
        answer("ALIEN_ABDUCTION", "HIGH", "?");
        assertPickYourself(suggest(token, "car won't start"));
        answer("FLAT_TYRE", "WHENEVER", "?");
        assertPickYourself(suggest(token, "car won't start"));
        for (String bad : List.of("not json", "{}", "{\"choices\":[]}", "{\"choices\":[{\"message\":{\"content\":\"sorry, no\"}}]}", "")) {
            reply = bad;
            assertPickYourself(suggest(token, "car won't start"));
        }
    }

    @Test
    void veryLongDescriptionsAreRefusedBeforeCallingTheProvider() throws Exception {
        String token = customer(newName());
        received = null;
        assertThat(suggest(token, "x".repeat(501)).getStatus()).isEqualTo(400);
        assertThat(received).isNull();
        assertThat(suggest(token, "x".repeat(500)).getStatus()).isEqualTo(200);
    }

    @Test
    void withoutAKeyTheRestOfTheAppIsUnaffected() throws Exception {
        AiProperties off = new AiProperties("", "http://127.0.0.1:1", "m", 1);
        assertThatThrownBy(() -> new FaultClassificationService(faultTypeRepo, off).classify("flat tyre"))
                .isInstanceOf(AiUnavailableException.class).hasMessageContaining("aren't switched on");
        assertThat(mvc.perform(get("/api/fault-types").header("Authorization", "Bearer " + customer(newName()))).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void theKeyIsNeverPrinted() {
        assertThat(new AiProperties(FAKE_KEY, "u", "m", 1).toString()).doesNotContain(FAKE_KEY);
    }
}
