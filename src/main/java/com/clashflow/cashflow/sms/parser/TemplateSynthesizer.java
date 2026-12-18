package com.clashflow.cashflow.sms.parser;

import lombok.Getter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地模板合成器：不依赖大模型，按关键词定位短信中的方向词、金额、余额、账户尾号，生成带捕获组的正则模板。
 * 用于大模型不可用或超时的兜底路径，生成结果仍会经过 {@link SmsTemplateValidator} 校验。
 */
public class TemplateSynthesizer {

    private static final Pattern MONEY = Pattern.compile("(?:RMB|CNY|￥|¥)?\\s*(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)");
    private static final Pattern TAIL_AFTER_KEYWORD = Pattern.compile(
            "(?:尾号|卡号|账号|账户|户名|一卡通|账户尾号)[^0-9]{0,8}(\\d{4,})");
    private static final Pattern TAIL_GENERIC = Pattern.compile("(?<!\\d)(\\d{4})(?!\\d)");

    private static final List<String> AMOUNT_KEYWORDS = List.of(
            "金额", "发生额", "交易额", "支出", "收入", "转出", "转入", "付款", "收款", "汇入", "汇出",
            "消费", "扣款", "入账", "存入", "支取", "取款", "实付");
    private static final List<String> BALANCE_KEYWORDS = List.of("余额", "可用余额", "结余", "当前余额");
    private static final List<String> DIRECTION_WORDS = List.of(
            "收入", "支出", "转入", "转出", "入账", "扣款", "存入", "支取", "汇入", "汇出", "取款", "收到", "付出");

    public Optional<GeneratedTemplate> synthesize(String sms, String name, String senderKeyword) {
        if (sms == null || sms.isBlank()) {
            return Optional.empty();
        }
        Span direction = findDirectionSpan(sms);
        Span balance = findBalanceSpan(sms);
        Span amount = findAmountSpan(sms, direction, balance);
        Span tail = findTailSpan(sms);
        if (direction == null || amount == null || balance == null || tail == null) {
            return Optional.empty();
        }

        List<Span> spans = new ArrayList<>(List.of(direction, amount, balance, tail));
        spans.sort(Comparator.comparingInt(Span::start));

        StringBuilder pattern = new StringBuilder();
        List<String> groups = new ArrayList<>();
        int cursor = 0;
        for (Span span : spans) {
            if (span.start() < cursor) {
                return Optional.empty();
            }
            appendEscaped(pattern, sms.substring(cursor, span.start()));
            pattern.append(span.regex());
            groups.add(span.group());
            cursor = span.end();
        }
        appendEscaped(pattern, sms.substring(cursor));

        String patternText = pattern.toString();
        try {
            SmsTemplateValidator.validate(patternText, groups);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }

        String templateName = (name == null || name.isBlank())
                ? "auto_" + (senderKeyword == null || senderKeyword.isBlank() ? "sms" : senderKeyword)
                : name;
        return Optional.of(new GeneratedTemplate(templateName, senderKeyword == null ? "" : senderKeyword,
                patternText, groups));
    }

    private record Span(String group, int start, int end, String regex) {
    }

    @Getter
    public static class GeneratedTemplate {
        private final String name;
        private final String senderKeyword;
        private final String patternText;
        private final List<String> groups;

        public GeneratedTemplate(String name, String senderKeyword, String patternText, List<String> groups) {
            this.name = name;
            this.senderKeyword = senderKeyword;
            this.patternText = patternText;
            this.groups = groups;
        }
    }

    private Span findDirectionSpan(String sms) {
        for (String word : DIRECTION_WORDS) {
            int idx = sms.indexOf(word);
            if (idx >= 0) {
                return new Span(SmsGroupNames.DIRECTION, idx, idx + word.length(), "(" + word + ")");
            }
        }
        return null;
    }

    private Span findBalanceSpan(String sms) {
        for (String keyword : BALANCE_KEYWORDS) {
            int idx = sms.indexOf(keyword);
            if (idx < 0) {
                continue;
            }
            Matcher matcher = MONEY.matcher(sms);
            matcher.region(idx + keyword.length(), sms.length());
            if (matcher.find()) {
                int start = matcher.start(1);
                int end = matcher.end(1);
                return new Span(SmsGroupNames.BALANCE, start, end, "(\\d[\\d,]*(?:\\.\\d{1,2})?)");
            }
        }
        return null;
    }

    private Span findAmountSpan(String sms, Span direction, Span balance) {
        for (String keyword : AMOUNT_KEYWORDS) {
            int idx = sms.indexOf(keyword);
            while (idx >= 0) {
                Matcher matcher = MONEY.matcher(sms);
                matcher.region(idx + keyword.length(), sms.length());
                if (matcher.find()) {
                    int start = matcher.start(1);
                    int end = matcher.end(1);
                    if (balance == null || end <= balance.start() || start >= balance.end()) {
                        return new Span(SmsGroupNames.AMOUNT, start, end, "(\\d[\\d,]*(?:\\.\\d{1,2})?)");
                    }
                }
                idx = sms.indexOf(keyword, idx + keyword.length());
            }
        }
        // 无金额关键词时，选取除余额外的第一个金额
        Matcher matcher = MONEY.matcher(sms);
        while (matcher.find()) {
            int start = matcher.start(1);
            int end = matcher.end(1);
            if (balance != null && start == balance.start() && end == balance.end()) {
                continue;
            }
            return new Span(SmsGroupNames.AMOUNT, start, end, "(\\d[\\d,]*(?:\\.\\d{1,2})?)");
        }
        return null;
    }

    private Span findTailSpan(String sms) {
        Matcher keywordMatcher = TAIL_AFTER_KEYWORD.matcher(sms);
        if (keywordMatcher.find()) {
            int start = keywordMatcher.start(1);
            int end = keywordMatcher.end(1);
            return new Span(SmsGroupNames.TAIL, start, end, "(\\d{4,})");
        }
        Matcher generic = TAIL_GENERIC.matcher(sms);
        if (generic.find()) {
            return new Span(SmsGroupNames.TAIL, generic.start(1), generic.end(1), "(\\d{4})");
        }
        return null;
    }

    public static String escapeRegex(String text) {
        StringBuilder sb = new StringBuilder();
        appendEscaped(sb, text);
        return sb.toString();
    }

    private static void appendEscaped(StringBuilder sb, String text) {
        for (char ch : text.toCharArray()) {
            if ("\\.[]{}()*+-?^$|".indexOf(ch) >= 0) {
                sb.append('\\');
            }
            sb.append(ch);
        }
    }
}
