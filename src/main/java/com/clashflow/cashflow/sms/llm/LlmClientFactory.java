package com.clashflow.cashflow.sms.llm;

import com.clashflow.cashflow.config.CashFlowProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 策略工厂：按配置中的 llm.provider 选择对应客户端，未知提供方回退到 Ollama。
 */
@Component
public class LlmClientFactory {

    private final Map<String, LlmClient> clients;
    private final CashFlowProperties properties;

    public LlmClientFactory(List<LlmClient> clients, CashFlowProperties properties) {
        this.clients = clients.stream().collect(Collectors.toMap(
                c -> c.providerName().toLowerCase(Locale.ROOT), Function.identity()));
        this.properties = properties;
    }

    public LlmClient current() {
        String provider = properties.getLlm().getProvider();
        return clients.getOrDefault(provider == null ? "ollama" : provider.toLowerCase(Locale.ROOT),
                clients.get("ollama"));
    }

    public List<String> providers() {
        return clients.keySet().stream().sorted().toList();
    }
}
