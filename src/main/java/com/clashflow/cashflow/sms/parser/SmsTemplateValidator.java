package com.clashflow.cashflow.sms.parser;

import java.util.List;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

/**
 * 模板字段校验：必填组、组顺序、正则合法性与捕获组数量一致。
 */
public final class SmsTemplateValidator {

    private SmsTemplateValidator() {
    }

    public static void validate(String patternText, List<String> groups) {
        List<String> normalized = groups == null ? List.of()
                : groups.stream().map(s -> s == null ? "" : s.trim()).filter(s -> !s.isEmpty()).toList();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("groups 不能为空");
        }
        if (!normalized.containsAll(SmsGroupNames.REQUIRED)) {
            throw new IllegalArgumentException("groups 需包含 tail/direction/amount/balance");
        }
        if (normalized.size() == 4 && !normalized.equals(SmsGroupNames.REQUIRED)) {
            throw new IllegalArgumentException("当仅有4个必填组时，groups 顺序必须为 tail,direction,amount,balance");
        }
        Pattern compiled;
        try {
            compiled = Pattern.compile(patternText == null ? "" : patternText.trim(), Pattern.DOTALL);
        } catch (PatternSyntaxException ex) {
            throw new IllegalArgumentException("正则表达式无效: " + ex.getMessage(), ex);
        }
        if (compiled.matcher("").groupCount() != normalized.size()) {
            throw new IllegalArgumentException(
                    "groups 数量(" + normalized.size() + ")需与正则捕获组数量("
                            + compiled.matcher("").groupCount() + ")一致");
        }
    }
}
