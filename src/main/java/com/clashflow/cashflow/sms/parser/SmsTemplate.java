package com.clashflow.cashflow.sms.parser;

import java.util.List;

/**
 * 解析模板：patternText 与 groups 一一对应，groups 中允许的组名见 {@link SmsGroupNames}。
 */
public record SmsTemplate(Long id, String name, String senderKeyword, String patternText,
                          List<String> groups, boolean enabled, int sortOrder) {
}
