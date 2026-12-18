package com.clashflow.cashflow.sms.parser;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.google.re2j.Matcher;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

/**
 * 多模板正则解析引擎：按模板顺序匹配，提取组 → 归一化账户尾号/方向/金额/日期。
 * 模板在调用前按 sort_order 排好序，第一条命中的模板即为解析规则。
 */
public class SmsParserEngine {

    private static final Logger log = LoggerFactory.getLogger(SmsParserEngine.class);

    public Optional<SmsParseResult> parse(String content, LocalDateTime receiveTime, List<SmsTemplate> templates) {
        LocalDateTime ref = receiveTime == null ? LocalDateTime.now() : receiveTime;
        for (SmsTemplate template : templates) {
            if (!template.enabled()) {
                continue;
            }
            Pattern pattern;
            try {
                pattern = Pattern.compile(template.patternText(), Pattern.DOTALL);
            } catch (PatternSyntaxException ex) {
                log.warn("invalid sms template id={} name={}: {}", template.id(), template.name(), ex.getMessage());
                continue;
            }
            Matcher matcher = pattern.matcher(content);
            if (!matcher.find()) {
                continue;
            }
            Map<String, String> groups = new HashMap<>();
            List<String> names = template.groups();
            for (int i = 0; i < names.size() && i < matcher.groupCount(); i++) {
                groups.put(names.get(i), matcher.group(i + 1));
            }
            try {
                SmsParseResult result = extract(groups, content, ref, template);
                if (result != null) {
                    return Optional.of(result);
                }
            } catch (Exception ex) {
                log.warn("extract failed for rule {}: {}", template.name(), ex.getMessage());
            }
        }
        return Optional.empty();
    }

    private SmsParseResult extract(Map<String, String> groups, String content, LocalDateTime ref, SmsTemplate template) {
        String tail = normalizeTail(groups.get(SmsGroupNames.TAIL));
        if (tail.length() != 4) {
            return null;
        }
        String directionWord = groups.get(SmsGroupNames.DIRECTION);
        String direction = directionWord == null ? null : SmsGroupNames.DIRECTION_MAP.get(directionWord.trim());
        if (direction == null) return null;

        BigDecimal amount = parseAmount(groups.get(SmsGroupNames.AMOUNT)).abs();
        BigDecimal balance = parseAmount(groups.get(SmsGroupNames.BALANCE));

        int day = parseInt(groups.get(SmsGroupNames.DAY), ref.getDayOfMonth());
        int month = parseInt(groups.get(SmsGroupNames.MONTH), 0);
        LocalDate txDate = inferDate(ref.toLocalDate(), day, month);

        String desc = groups.getOrDefault(SmsGroupNames.DESC, "");
        desc = desc == null ? "" : desc.trim();

        String bankHint = groups.getOrDefault("bank", "");
        if (bankHint == null) bankHint = "";
        if (bankHint.isEmpty()) {
            bankHint = detectBankKeyword(content);
            if (bankHint.isEmpty() && template.senderKeyword() != null && template.senderKeyword().contains("银行")) bankHint = template.senderKeyword().trim();
        }

        return new SmsParseResult(tail, txDate, direction, amount, balance, bankHint, desc, template.name());
    }

    public static String normalizeTail(String raw) {
        if (raw == null) {
            return "";
        }
        String digits = raw.replaceAll("\\D", "");
        return digits.length() >= 4 ? digits.substring(digits.length() - 4) : digits;
    }

    public static BigDecimal parseAmount(String raw) {
        if (raw == null || !raw.trim().matches("-?(?:[0-9]{1,3}(?:[,，][0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("金额格式不合法");
        }
        BigDecimal value = new BigDecimal(raw.replace(",", "").replace("，", "").trim());
        if (value.precision() - value.scale() > 16) throw new IllegalArgumentException("金额超出范围");
        return value;
    }

    static LocalDate inferDate(LocalDate ref, int day, int month) {
        if (month > 0) {
            int year = ref.getYear();
            if (month > ref.getMonthValue()) {
                year -= 1;
            }
            try {
                return LocalDate.of(year, month, day);
            } catch (Exception ignored) {
                // fall through to day-only inference
            }
        }
        int year = ref.getYear();
        int monthGuess = ref.getMonthValue();
        if (day > ref.getDayOfMonth() + 1) {
            monthGuess -= 1;
            if (monthGuess == 0) {
                monthGuess = 12;
                year -= 1;
            }
        }
        try {
            return LocalDate.of(year, monthGuess, day);
        } catch (Exception ex) {
            return ref;
        }
    }

    static int parseInt(String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw.replaceAll("\\D", ""));
        } catch (Exception ex) {
            return defaultValue;
        }
    }

    static String detectBankKeyword(String content) {
        for (String keyword : SmsGroupNames.BANK_KEYWORDS) {
            if (content.contains(keyword)) {
                return keyword;
            }
        }
        return "";
    }
}
