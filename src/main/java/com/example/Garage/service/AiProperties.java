package com.example.Garage.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which AI service to use (application.properties, ai.*). Any provider with an OpenAI-style
 * /chat/completions endpoint and strict JSON-schema answers works: Groq (the default), OpenAI, ...
 */
@ConfigurationProperties("ai")
public record AiProperties(String apiKey, String baseUrl, String model, int timeoutSeconds) {

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    /** Records print every field by default; keep the key out of logs. */
    @Override
    public String toString() {
        return "AiProperties[baseUrl=" + baseUrl + ", model=" + model + ", configured=" + configured() + "]";
    }
}
