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
public class SiliconFlowLlmClient implements LlmClient {

    private final CashFlowProperties properties;
    private final RestClient restClient;

    public SiliconFlowLlmClient(CashFlowProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(properties.getLlm().getTimeoutSeconds()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public String providerName() {
        return "siliconflow";
    }

    @Override
    public String chat(String systemPrompt, String userPrompt, String model, int maxTokens) {
        CashFlowProperties.Llm llm = properties.getLlm();
        String useModel = (model == null || model.isBlank()) ? llm.getSiliconflowModel() : model;
        Map<String, Object> body = Map.of(
                "model", useModel,
                "max_tokens", Math.max(16, maxTokens),
                "temperature", 0.1,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)));
        JsonNode response = restClient.post()
                .uri(llm.getSiliconflowUrl())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + llm.getSiliconflowApiKey())
                .body(body)
                .retrieve()
                .body(JsonNode.class);
        if (response == null) {
            return "";
        }
        return response.path("choices").path(0).path("message").path("content").asText("");
    }
}
