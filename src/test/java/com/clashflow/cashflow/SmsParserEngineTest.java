package com.clashflow.cashflow;

import com.clashflow.cashflow.sms.parser.SmsParseResult;
import com.clashflow.cashflow.sms.parser.SmsParserEngine;
import com.clashflow.cashflow.sms.parser.SmsTemplate;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SmsParserEngineTest {

    private final SmsParserEngine engine = new SmsParserEngine();

    private static SmsTemplate incomeTemplate() {
        return new SmsTemplate(1L, "演示银行A-收入", "演示银行A",
                "【演示银行A】您尾号(\\d{4})的账户(收入|支出)人民币([\\d,]+(?:\\.\\d+)?)元，余额([\\d,]+(?:\\.\\d+)?)元。",
                List.of("tail", "direction", "amount", "balance"), true, 10);
    }

    @Test
    void parsesIncomeAndNormalizesValues() {
        String sms = "【演示银行A】您尾号7001的账户收入人民币12,500.50元，余额88,000.00元。";
        Optional<SmsParseResult> result = engine.parse(sms, LocalDateTime.of(2026, 1, 5, 9, 30), List.of(incomeTemplate()));

        assertTrue(result.isPresent());
        SmsParseResult r = result.get();
        assertEquals("7001", r.accountTail());
        assertEquals("in", r.direction());
        assertEquals(new BigDecimal("12500.50"), r.amount());
        assertEquals(new BigDecimal("88000.00"), r.balance());
        assertEquals("2026-01-05", r.date().toString());
        assertEquals("演示银行A", r.bankHint());
        assertEquals("演示银行A-收入", r.rule());
    }

    @Test
    void parsesExpenseAsOut() {
        String sms = "【演示银行A】您尾号7001的账户支出人民币300元，余额100元。";
        SmsParseResult r = engine.parse(sms, LocalDateTime.of(2026, 3, 2, 8, 0), List.of(incomeTemplate())).orElseThrow();

        assertEquals("out", r.direction());
        assertEquals(0, new BigDecimal("300").compareTo(r.amount()));
        assertEquals(0, new BigDecimal("100").compareTo(r.balance()));
    }

    @Test
    void dayInFutureInfersPreviousMonth() {
        SmsTemplate t = new SmsTemplate(2L, "演示银行B-带日期", "演示银行B",
                "演示银行B尾号(\\d{4})于(\\d{1,2})日(收入|支出)(\\d+(?:\\.\\d+)?)元余额(\\d+(?:\\.\\d+)?)元",
                List.of("tail", "day", "direction", "amount", "balance"), true, 10);
        String sms = "演示银行B尾号7002于28日支出500.50元余额900.00元";
        SmsParseResult r = engine.parse(sms, LocalDateTime.of(2026, 3, 2, 8, 0), List.of(t)).orElseThrow();

        assertEquals("2026-02-28", r.date().toString());
        assertEquals("7002", r.accountTail());
        assertEquals(new BigDecimal("500.50"), r.amount());
    }

    @Test
    void skipsInvalidTemplateAndFallsBackToNextOne() {
        SmsTemplate broken = new SmsTemplate(1L, "broken", "", "[unclosed(", List.of("tail"), true, 1);
        SmsParseResult r = engine.parse("【演示银行A】您尾号7001的账户收入人民币100元，余额200元。",
                        LocalDateTime.now(), List.of(broken, incomeTemplate()))
                .orElseThrow();

        assertEquals("7001", r.accountTail());
    }

    @Test
    void ignoresDisabledTemplate() {
        SmsTemplate disabled = new SmsTemplate(1L, "disabled", "", "(\\d{4})(收入|支出)(\\d+)(\\d+)",
                List.of("tail", "direction", "amount", "balance"), false, 1);
        Optional<SmsParseResult> result = engine.parse("【演示银行A】您尾号7001的账户收入人民币100元，余额200元。",
                LocalDateTime.now(), List.of(disabled));

        assertTrue(result.isEmpty());
    }

    @Test
    void returnsEmptyWhenNothingMatches() {
        Optional<SmsParseResult> result = engine.parse("今天天气不错，没有流水",
                LocalDateTime.now(), List.of(incomeTemplate()));

        assertTrue(result.isEmpty());
    }

    @Test
    void tailKeepsLastFourDigits() {
        assertEquals("7001", SmsParserEngine.normalizeTail("0000000000007001"));
        assertEquals("7001", SmsParserEngine.normalizeTail("****7001"));
        assertEquals("12", SmsParserEngine.normalizeTail("12"));
    }
}
