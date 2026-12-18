package com.clashflow.cashflow.sms.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record SmsTemplateCreateRequest(
        @NotBlank(message = "name 不能为空") @Size(max = 128) String name,
        @Size(max = 64) String senderKeyword,
        @NotBlank(message = "pattern_text 不能为空") String patternText,
        @NotNull(message = "groups 不能为空") List<String> groups,
        Boolean isEnabled,
        @Min(0) @Max(10000) Integer sortOrder) {
}
