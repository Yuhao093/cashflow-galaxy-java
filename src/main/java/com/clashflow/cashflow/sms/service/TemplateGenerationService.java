package com.clashflow.cashflow.sms.service;

import com.clashflow.cashflow.common.BizException;
import com.clashflow.cashflow.config.CashFlowProperties;
import com.clashflow.cashflow.sms.dto.SmsTemplateGenerateRequest;
import com.clashflow.cashflow.sms.llm.LlmClient;
import com.clashflow.cashflow.sms.llm.LlmClientFactory;
import com.clashflow.cashflow.sms.parser.SmsGroupNames;
import com.clashflow.cashflow.sms.parser.SmsParseResult;
import com.clashflow.cashflow.sms.parser.SmsParserEngine;
import com.clashflow.cashflow.sms.parser.SmsTemplate;
import com.clashflow.cashflow.sms.parser.SmsTemplateValidator;
import com.clashflow.cashflow.sms.parser.TemplateSynthesizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.google.re2j.Pattern;

/**
 * 正则模板生成：优先调用大模型（Prompt 约束输出 JSON），失败时降级到本地合成器。
 */
@Service
public class TemplateGenerationService {

    private static final Logger log = LoggerFactory.getLogger(TemplateGenerationService.class);

    private static final String SYSTEM_PROMPT = """
            你是银行短信正则模板工程师。请根据输入短信生成可用于 RE2/J（不支持回溯引用与环视） 的 regex。
            只输出 JSON，不要输出额外文字、不要 markdown 代码块。JSON 键必须包含：
            name,sender_keyword,pattern_text,groups,explanation,sample_extract。
            groups 必须是捕获组名称数组，顺序与 pattern 捕获组一致。
            允许组名：tail,day,_month,hms,_hour,_minute,channel,direction,desc,amount,balance。
            必须包含 tail,direction,amount,balance。
            严格要求：pattern 仅使用普通捕获组()，不要使用 Java 命名捕获组，其他括号使用 (?:...) 非捕获组。
            groups 数组长度必须与 pattern 捕获组数量完全一致。
            tail 必须是本方账户后四位数字；若短信中出现多个账号，优先提取“贵司账号/您账户/尾号”对应账号。
            explanation 请控制在 30 字以内，sample_extract 仅保留 tail,direction,amount,balance 四个键。
            """;

    private final CashFlowProperties properties;
    private final LlmClientFactory llmClientFactory;
    private final TemplateSynthesizer synthesizer;
    private final SmsParserEngine parserEngine;
    private final ObjectMapper objectMapper;

    public TemplateGenerationService(CashFlowProperties properties,
                                     LlmClientFactory llmClientFactory,
                                     ObjectMapper objectMapper) {
        this.properties = properties;
        this.llmClientFactory = llmClientFactory;
        this.synthesizer = new TemplateSynthesizer();
        this.parserEngine = new SmsParserEngine();
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> generate(SmsTemplateGenerateRequest request) {
        String llmError = null;
        if (properties.getLlm().isEnabled()) {
            try {
                return generateByLlm(request);
            } catch (Exception ex) {
                llmError = ex.getMessage();
                log.warn("LLM template generation failed, fallback to local synthesizer: {}", llmError);
            }
        }
        Optional<TemplateSynthesizer.GeneratedTemplate> synthesized =
                synthesizer.synthesize(request.content(), request.name(), request.senderKeyword());
        if (synthesized.isEmpty()) {
            throw new BizException(400, "模板生成失败："
                    + (llmError == null ? "短信缺少可识别字段，本地合成未命中" : "LLM 调用失败（" + llmError + "）且本地合成未命中"));
        }
        TemplateSynthesizer.GeneratedTemplate template = synthesized.get();
        return toResultMap(template.getName(), template.getSenderKeyword(), template.getPatternText(),
                template.getGroups(), "本地规则合成（LLM 不可用兜底）", request.content());
    }

    private Map<String, Object> generateByLlm(SmsTemplateGenerateRequest request) {
        CashFlowProperties.Llm llm = properties.getLlm();
        LlmClient client = llmClientFactory.current();
        String userPrompt = "短信内容：" + request.content()
                + "\n模板名称：" + (request.name() == null ? "" : request.name())
                + "\n发送方关键词：" + (request.senderKeyword() == null ? "" : request.senderKeyword())
                + "\n请输出 JSON。";
        String content = client.chat(SYSTEM_PROMPT, userPrompt, request.model(), llm.getMaxTokens());
        JsonNode json = parseJsonObject(content);
        if (json == null) {
            throw new IllegalArgumentException("LLM 输出不是合法 JSON");
        }
        String pattern = text(json, "pattern_text");
        if (pattern.isEmpty()) {
            pattern = text(json, "pattern");
        }
        List<String> groups = new ArrayList<>();
        JsonNode groupsNode = json.path("groups");
        if (groupsNode.isArray()) {
            for (JsonNode item : groupsNode) {
                String name = item.asText("").trim();
                if (!name.isEmpty()) {
                    groups.add(SmsGroupNames.ALIASES.getOrDefault(name, name));
                }
            }
        }
        String patternText = pattern.trim();
        groups = repairGroups(patternText, groups);
        SmsTemplateValidator.validate(patternText, groups);

        String name = text(json, "name");
        if (request.name() != null && !request.name().isBlank()) {
            name = request.name().trim();
        }
        if (name.isEmpty()) {
            name = "LLM生成模板";
        }
        String senderKeyword = text(json, "sender_keyword");
        if (senderKeyword.isEmpty() && request.senderKeyword() != null) {
            senderKeyword = request.senderKeyword().trim();
        }
        String explanation = text(json, "explanation");
        return toResultMap(name, senderKeyword, patternText, groups, explanation, request.content());
    }

    /**
     * 捕获组修复：多余组按数量截断（保留位置映射），不足则无法修复。
     */
    private List<String> repairGroups(String patternText, List<String> groups) {
        int expected;
        try {
            expected = Pattern.compile(patternText, Pattern.DOTALL).matcher("").groupCount();
        } catch (Exception ex) {
            throw new IllegalArgumentException("正则表达式无效: " + ex.getMessage());
        }
        if (groups.size() == expected) {
            return groups;
        }
        if (groups.size() > expected) {
            return new ArrayList<>(groups.subList(0, expected));
        }
        throw new IllegalArgumentException("groups 数量(" + groups.size() + ")少于正则捕获组数量(" + expected + ")");
    }

    private Map<String, Object> toResultMap(String name, String senderKeyword, String patternText,
                                            List<String> groups, String explanation, String sms) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", name);
        result.put("sender_keyword", senderKeyword == null ? "" : senderKeyword);
        result.put("pattern_text", patternText);
        result.put("groups", groups);
        result.put("explanation", explanation == null ? "" : explanation);
        result.put("sample_extract", sampleExtract(sms, name, senderKeyword, patternText, groups));
        return result;
    }

    private Map<String, Object> sampleExtract(String sms, String name, String senderKeyword,
                                              String patternText, List<String> groups) {
        SmsTemplate template = new SmsTemplate(0L, name, senderKeyword, patternText, groups, true, 0);
        Optional<SmsParseResult> parsed = parserEngine.parse(sms, LocalDateTime.now(), List.of(template));
        Map<String, Object> sample = new LinkedHashMap<>();
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException("生成的规则不能解析输入样例");
        }
        SmsParseResult r = parsed.get();
        sample.put("tail", r.accountTail());
        sample.put("direction", r.direction());
        sample.put("amount", r.amount());
        sample.put("balance", r.balance());
        return sample;
    }

    public Map<String, Object> models() {
        CashFlowProperties.Llm llm = properties.getLlm();
        List<String> models = "siliconflow".equalsIgnoreCase(llm.getProvider())
                ? List.of(llm.getSiliconflowModel())
                : List.of(llm.getOllamaModel());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("provider", llm.getProvider());
        data.put("enabled", llm.isEnabled());
        data.put("models", models);
        data.put("providers", llmClientFactory.providers());
        return data;
    }

    public Map<String, Object> probe(String model) {
        CashFlowProperties.Llm llm = properties.getLlm();
        CashFlowProperties.Llm probeLlm = llm;
        long start = System.currentTimeMillis();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("provider", probeLlm.getProvider());
        String configuredModel = "siliconflow".equalsIgnoreCase(probeLlm.getProvider())
                ? probeLlm.getSiliconflowModel() : probeLlm.getOllamaModel();
        data.put("model", model == null || model.isBlank() ? configuredModel : model);
        if (!llm.isEnabled()) {
            data.put("available", false);
            data.put("message", "默认演示未启用模型服务");
            data.put("elapsed_ms", 0);
            return data;
        }
        try {
            String reply = llmClientFactory.current().chat("只回复 OK", "ping", model, 8);
            data.put("available", reply != null && !reply.isBlank());
        } catch (Exception ex) {
            data.put("available", false);
            data.put("message", ex.getMessage());
        }
        data.put("elapsed_ms", System.currentTimeMillis() - start);
        return data;
    }

    private JsonNode parseJsonObject(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        int fence = text.indexOf("```");
        if (fence >= 0) {
            int firstLine = text.indexOf('\n', fence);
            int endFence = text.lastIndexOf("```");
            if (firstLine > 0 && endFence > firstLine) {
                text = text.substring(firstLine + 1, endFence).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(text.substring(start, end + 1));
        } catch (Exception ex) {
            return null;
        }
    }

    private String text(JsonNode json, String field) {
        JsonNode node = json.get(field);
        return node == null || node.isNull() ? "" : node.asText("").trim();
    }
}
