package com.clashflow.cashflow.contract.model;

import com.clashflow.cashflow.config.CashFlowProperties;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型与OCR集成配置状态。只返回是否可用和非敏感配置，不回显API Key。
 */
@Service
public class ModelIntegrationService {

    private final CashFlowProperties properties;
    private final ContractVlmClient vlmClient;

    public ModelIntegrationService(CashFlowProperties properties, ContractVlmClient vlmClient) {
        this.properties = properties;
        this.vlmClient = vlmClient;
    }

    public Map<String, Object> status() {
        CashFlowProperties.Llm llm = properties.getLlm();
        CashFlowProperties.Ocr ocr = properties.getOcr();
        CashFlowProperties.Vlm vlm = properties.getVlm();

        boolean llmReady = llm.isEnabled()
                && ("ollama".equalsIgnoreCase(llm.getProvider())
                ? notBlank(llm.getOllamaUrl()) && notBlank(llm.getOllamaModel())
                : notBlank(llm.getSiliconflowUrl())
                && notBlank(llm.getSiliconflowApiKey())
                && notBlank(llm.getSiliconflowModel()));

        boolean externalOcr = ocr.isEnabled()
                && ("http".equalsIgnoreCase(ocr.getProvider()) || "remote".equalsIgnoreCase(ocr.getProvider()))
                && notBlank(ocr.getBaseUrl());
        boolean scriptOcr = ocr.isEnabled()
                && "script".equalsIgnoreCase(ocr.getProvider())
                && notBlank(ocr.getExternalSkillScript());

        Map<String, Object> llmStatus = new LinkedHashMap<>();
        llmStatus.put("enabled", llm.isEnabled());
        llmStatus.put("ready", llmReady);
        llmStatus.put("provider", llm.getProvider());
        llmStatus.put("model", "ollama".equalsIgnoreCase(llm.getProvider())
                ? llm.getOllamaModel() : llm.getSiliconflowModel());
        llmStatus.put("timeout_seconds", llm.getTimeoutSeconds());

        Map<String, Object> ocrStatus = new LinkedHashMap<>();
        ocrStatus.put("enabled", ocr.isEnabled());
        ocrStatus.put("provider", ocr.getProvider());
        ocrStatus.put("local_text_parser", true);
        ocrStatus.put("external_service_ready", externalOcr || scriptOcr);
        ocrStatus.put("base_url_configured", notBlank(ocr.getBaseUrl()));
        ocrStatus.put("model_configured", notBlank(ocr.getModel()));
        ocrStatus.put("default_max_pages", ocr.getDefaultMaxPages());
        ocrStatus.put("dpi", ocr.getDpi());
        ocrStatus.put("timeout_seconds", ocr.getTimeoutSeconds());

        Map<String, Object> vlmStatus = new LinkedHashMap<>();
        vlmStatus.put("enabled", vlm.isEnabled());
        vlmStatus.put("ready", vlmClient.ready());
        vlmStatus.put("provider", vlm.getProvider());
        vlmStatus.put("base_url_configured", notBlank(vlm.getBaseUrl()));
        vlmStatus.put("model_configured", notBlank(vlm.getModel()));
        vlmStatus.put("timeout_seconds", vlm.getTimeoutSeconds());
        vlmStatus.put("max_pages", vlm.getMaxPages());
        vlmStatus.put("prompt_version", vlm.getPromptVersion());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("llm", llmStatus);
        result.put("ocr", ocrStatus);
        result.put("vlm", vlmStatus);
        return result;
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
