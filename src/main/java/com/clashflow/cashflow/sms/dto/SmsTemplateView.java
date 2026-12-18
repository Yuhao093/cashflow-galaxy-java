package com.clashflow.cashflow.sms.dto;

import java.util.List;

public record SmsTemplateView(Long id,
                              String name,
                              String senderKeyword,
                              String patternText,
                              List<String> groups,
                              boolean isEnabled,
                              int sortOrder) {
}
