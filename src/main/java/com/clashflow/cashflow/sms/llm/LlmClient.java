package com.clashflow.cashflow.sms.llm;

/**
 * 大模型调用策略接口：不同提供方（Ollama / SiliconFlow）实现同一对话契约。
 */
public interface LlmClient {

    String providerName();

    String chat(String systemPrompt, String userPrompt, String model, int maxTokens);
}
