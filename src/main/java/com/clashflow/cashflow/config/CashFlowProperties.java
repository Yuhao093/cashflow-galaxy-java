package com.clashflow.cashflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.List;

@Data
@ConfigurationProperties(prefix = "cashflow")
public class CashFlowProperties {

    private String corsOrigins = "http://localhost:5173,http://127.0.0.1:5173";
    private boolean redisEnabled = true;
    private boolean seedDemoData = false;
    private Llm llm = new Llm();
    private Ocr ocr = new Ocr();
    private Vlm vlm = new Vlm();

    public List<String> corsOriginList() {
        return Arrays.stream(corsOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    @Data
    public static class Llm {
        private boolean enabled = true;
        private String provider = "ollama";
        private String ollamaUrl = "http://localhost:11434/api/chat";
        private String ollamaModel = "qwen2.5:14b";
        private String siliconflowUrl = "https://api.siliconflow.cn/v1/chat/completions";
        private String siliconflowApiKey = "";
        private String siliconflowModel = "Qwen/Qwen2.5-72B-Instruct";
        private int timeoutSeconds = 35;
        private int maxTokens = 768;
    }

    @Data
    public static class Ocr {
        private boolean enabled = false;
        private String provider = "local";
        private String baseUrl = "";
        private String apiKey = "";
        private String model = "";
        private int timeoutSeconds = 240;
        private int defaultMaxPages = 12;
        private int maxFileSizeMb = 50;
        private int dpi = 170;
        private int pageChunk = 4;
        private int taskTimeoutSeconds = 1800;
        private String externalSkillScript = "";
        private String externalSkillPython = "python3";
        private int externalSkillTimeoutSeconds = 240;
    }

    @Data
    public static class Vlm {
        private boolean enabled = false;
        private String provider = "openai_compatible";
        private String baseUrl = "";
        private String apiKey = "";
        private String model = "";
        private int timeoutSeconds = 120;
        private int maxPages = 12;
        private int maxImageBytes = 10 * 1024 * 1024;
        private String promptVersion = "contract-extract-v1";
        private int maxTokens = 2048;
    }

}
