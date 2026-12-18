package com.clashflow.cashflow.sms.parser;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 单条短信解析结果。
 */
public record SmsParseResult(String accountTail,
                             LocalDate date,
                             String direction,
                             BigDecimal amount,
                             BigDecimal balance,
                             String bankHint,
                             String description,
                             String rule) {
}
