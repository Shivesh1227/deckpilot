package com.st.deckpilot.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Google Gemini API (generateContent), JSON response mode. First choice. */
@Component
@Order(1)
public class GeminiClient implements LlmClient {

    private final String apiKey;
    private final String model;
    private final RestClient http;

    public GeminiClient(@Value("${deckpilot.ai.gemini.api-key:}") String apiKey,
                        @Value("${deckpilot.ai.gemini.model:gemini-flash-lite-latest}") String model,
                        @Value("${deckpilot.ai.timeout-seconds:60}") int timeout) {
        this.apiKey = apiKey;
        this.model = model;
        this.http = HttpLlm.client("https://generativelanguage.googleapis.com", timeout);
    }

    @Override
    public String name() {
        return "Gemini";
    }

    @Override
    public boolean configured() {
        return !apiKey.isBlank();
    }

    @Override
    public boolean supportsImages() {
        return true;
    }

    @Override
    public String complete(String system, List<Turn> turns) {
        List<Map<String, Object>> contents = new ArrayList<>();
        for (Turn t : turns) {
            List<Map<String, Object>> parts = new ArrayList<>();
            for (Image img : t.images()) {
                parts.add(Map.of("inlineData", Map.of("mimeType", img.mimeType(), "data", img.data())));
            }
            parts.add(Map.of("text", t.content()));
            contents.add(Map.of("role", "assistant".equals(t.role()) ? "model" : "user", "parts", parts));
        }
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", system))),
                "contents", contents,
                "generationConfig", Map.of("responseMimeType", "application/json", "temperature", 0.6));

        JsonNode res = HttpLlm.call(name(), () -> http.post()
                .uri("/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));

        StringBuilder text = new StringBuilder();
        if (res != null) {
            for (JsonNode part : res.path("candidates").path(0).path("content").path("parts")) {
                if (!part.path("thought").asBoolean(false)) {
                    text.append(part.path("text").asText(""));
                }
            }
        }
        if (text.isEmpty()) {
            String reason = res == null ? "" : res.path("promptFeedback").path("blockReason").asText("");
            throw new AiException("empty_answer", reason.isEmpty()
                    ? "Gemini returned an empty answer" : "Gemini blocked the request (" + reason + ")", true);
        }
        return text.toString();
    }
}
