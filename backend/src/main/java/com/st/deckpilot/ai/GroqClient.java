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

/** Groq (OpenAI-compatible chat completions), JSON mode. Used when Gemini fails or is out of quota. */
@Component
@Order(2)
public class GroqClient implements LlmClient {

    private final String apiKey;
    private final String model;
    private final RestClient http;

    public GroqClient(@Value("${deckpilot.ai.groq.api-key:}") String apiKey,
                      @Value("${deckpilot.ai.groq.model:openai/gpt-oss-120b}") String model,
                      @Value("${deckpilot.ai.timeout-seconds:60}") int timeout) {
        this.apiKey = apiKey;
        this.model = model;
        this.http = HttpLlm.client("https://api.groq.com", timeout);
    }

    @Override
    public String name() {
        return "Groq";
    }

    @Override
    public boolean configured() {
        return !apiKey.isBlank();
    }

    @Override
    public String complete(String system, List<Turn> turns) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", system));
        for (Turn t : turns) {
            messages.add(Map.of("role", "assistant".equals(t.role()) ? "assistant" : "user", "content", t.content()));
        }
        Map<String, Object> body = Map.of(
                "model", model,
                "messages", messages,
                "temperature", 0.6,
                "response_format", Map.of("type", "json_object"));

        JsonNode res = HttpLlm.call(name(), () -> http.post()
                .uri("/openai/v1/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));

        String text = res == null ? "" : res.path("choices").path(0).path("message").path("content").asText("");
        if (text.isBlank()) {
            throw new AiException("empty_answer", "Groq returned an empty answer", true);
        }
        return text;
    }
}
