package com.clashflow.cashflow.sms.llm;

import com.clashflow.cashflow.config.CashFlowProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class OllamaLlmClient implements LlmClient {

    private final CashFlowProperties properties;
    private final RestClient restClient;

    public OllamaLlmClient(CashFlowProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(properties.getLlm().getTimeoutSeconds()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public String providerName() {
        return "ollama";
    }

    @Override
    public String chat(String systemPrompt, String userPrompt, String model, int maxTokens) {
        CashFlowProperties.Llm llm = properties.getLlm();
        String useModel = (model == null || model.isBlank()) ? llm.getOllamaModel() : model;
        Map<String, Object> body = Map.of(
                "model", useModel,
                "stream", false,
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)),
                "options", Map.of("num_predict", Math.max(16, maxTokens)));
        JsonNode response = restClient.post()
                .uri(llm.getOllamaUrl())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
        return response == null ? "" : response.path("message").path("content").asText("");
    }
}
