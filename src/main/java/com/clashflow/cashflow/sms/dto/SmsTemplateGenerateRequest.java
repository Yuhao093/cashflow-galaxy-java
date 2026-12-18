package com.clashflow.cashflow.sms.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SmsTemplateGenerateRequest(
        @NotBlank(message = "content 不能为空") String content,
        @Size(max = 128) String name,
        @Size(max = 64) String senderKeyword,
        @Size(max = 128) String model) {
}
