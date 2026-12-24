package com.example.Garage.service;

import com.example.Garage.Dto.FaultClassifyResponse;
import com.example.Garage.Model.FaultType;
import com.example.Garage.Repository.FaultTypeRepo;
import com.example.Garage.exception.AiUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Classifies a customer's free-text fault description into one of the garage's configured
 * FaultType rows, using an OpenAI-style chat completions API (see AiProperties) with a strict JSON
 * schema response format so the model can only pick from the fault types that actually exist.
 *
 * It is an optional helper: whatever goes wrong here, the customer gets a short message and picks
 * the fault from the list instead. Only the description is sent, never the customer's account details.
 */
@Service
@Slf4j
public class FaultClassificationService {

    private static final List<String> URGENCY_LEVELS = List.of("LOW", "MEDIUM", "HIGH", "EMERGENCY");
    private static final String PICK_YOURSELF = " Please pick the problem from the list.";

    private final FaultTypeRepo faultTypeRepo;
    private final AiProperties ai;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient;

    public FaultClassificationService(FaultTypeRepo faultTypeRepo, AiProperties ai) {
        this.faultTypeRepo = faultTypeRepo;
        this.ai = ai;
        Duration timeout = Duration.ofSeconds(ai.timeoutSeconds());
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
        http.setReadTimeout(timeout);
        this.restClient = RestClient.builder().requestFactory(http).build();
    }

    public FaultClassifyResponse classify(String description) {
        if (!ai.configured()) {
            throw new AiUnavailableException("AI suggestions aren't switched on." + PICK_YOURSELF);
        }

        List<FaultType> faultTypes = faultTypeRepo.findAll();
        if (faultTypes.isEmpty()) {
            throw new IllegalStateException("No fault types are configured yet.");
        }

        String rawResponse = ask(requestBody(description, faultTypes));

        try {
            JsonNode root = objectMapper.readTree(rawResponse);
            JsonNode answer = objectMapper.readTree(root.path("choices").path(0).path("message").path("content").asText());
            String name = answer.path("faultType").asText();
            String urgency = answer.path("urgency").asText();
            FaultType matched = faultTypes.stream().filter(f -> f.getName().equals(name)).findFirst().orElse(null);
            if (matched != null && URGENCY_LEVELS.contains(urgency)) {
                return new FaultClassifyResponse(matched.getId(), matched.getName(), urgency, answer.path("explanation").asText());
            }
            log.warn("AI answer doesn't match the schema (model {}): faultType='{}', urgency='{}'", ai.model(), name, urgency);
        } catch (Exception e) {
            log.warn("AI answer isn't readable (model {}): {}", ai.model(), e.toString());
        }
        throw new AiUnavailableException("The AI couldn't work this one out." + PICK_YOURSELF);
    }

    private String ask(Map<String, Object> requestBody) {
        try {
            return restClient.post()
                    .uri(ai.baseUrl() + "/chat/completions")
                    .header("Authorization", "Bearer " + ai.apiKey().trim())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 429) {
                log.warn("AI provider quota reached at {} (model {})", ai.baseUrl(), ai.model());
                throw new AiUnavailableException("AI suggestions are busy right now." + PICK_YOURSELF);
            }
            // 401 = wrong key, 400/404 = wrong model or address: an owner has to fix the AI_* settings
            log.error("AI provider {} answered {} for model {}{}", ai.baseUrl(), status, ai.model(),
                    status == 401 ? ": check AI_API_KEY" : status == 400 || status == 404 ? ": check AI_MODEL and AI_BASE_URL" : "");
        } catch (Exception e) {
            log.warn("AI provider {} didn't answer within {} s: {}", ai.baseUrl(), ai.timeoutSeconds(), e.toString());
        }
        throw new AiUnavailableException("AI suggestions aren't available right now." + PICK_YOURSELF);
    }

    private Map<String, Object> requestBody(String description, List<FaultType> faultTypes) {
        String faultList = faultTypes.stream()
                .map(f -> "- " + f.getName() + ": " + f.getDescription())
                .reduce((a, b) -> a + "\n" + b)
                .orElse("");

        return Map.of(
                "model", ai.model(),
                "messages", List.of(
                        Map.of("role", "system", "content",
                                "You are a vehicle fault triage assistant for a roadside garage booking app. " +
                                        "Given a customer's plain-English description of a problem, pick the single " +
                                        "best-matching fault type from the list provided, and rate how urgent it is."),
                        Map.of("role", "user", "content",
                                "Available fault types:\n" + faultList +
                                        "\n\nCustomer's description: \"" + description + "\"")
                ),
                "response_format", Map.of(
                        "type", "json_schema",
                        "json_schema", Map.of(
                                "name", "fault_classification",
                                "strict", true,
                                "schema", Map.of(
                                        "type", "object",
                                        "properties", Map.of(
                                                "faultType", Map.of(
                                                        "type", "string",
                                                        "enum", faultTypes.stream().map(FaultType::getName).toList()),
                                                "urgency", Map.of("type", "string", "enum", URGENCY_LEVELS),
                                                "explanation", Map.of("type", "string")
                                        ),
                                        "required", List.of("faultType", "urgency", "explanation"),
                                        "additionalProperties", false
                                )
                        )
                )
        );
    }
}
