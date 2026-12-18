package com.clashflow.cashflow.sms.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.util.List;

public record SmsTemplateUpdateRequest(
        @Size(max = 128) String name,
        @Size(max = 64) String senderKeyword,
        String patternText,
        List<String> groups,
        Boolean isEnabled,
        @Min(0) @Max(10000) Integer sortOrder) {
}
