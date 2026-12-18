package com.clashflow.cashflow;

import com.clashflow.cashflow.sms.parser.SmsParseResult;
import com.clashflow.cashflow.sms.parser.SmsParserEngine;
import com.clashflow.cashflow.sms.parser.SmsTemplate;
import com.clashflow.cashflow.sms.parser.SmsTemplateValidator;
import com.clashflow.cashflow.sms.parser.TemplateSynthesizer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TemplateSynthesizerTest {

    private final TemplateSynthesizer synthesizer = new TemplateSynthesizer();
    private final SmsParserEngine engine = new SmsParserEngine();

    @Test
    void synthesizesExpenseSmsAndRoundTripsThroughParser() {
        String sms = "【演示银行B】您尾号7002的账户于12月18日支出人民币1,280.00元，余额5,600.50元。";

        TemplateSynthesizer.GeneratedTemplate generated =
                synthesizer.synthesize(sms, "演示银行B-支出", "演示银行B").orElseThrow();

        SmsTemplateValidator.validate(generated.getPatternText(), generated.getGroups());
        assertEquals(List.of("tail", "direction", "amount", "balance"), generated.getGroups());

        SmsTemplate template = new SmsTemplate(0L, generated.getName(), generated.getSenderKeyword(),
                generated.getPatternText(), generated.getGroups(), true, 0);
        SmsParseResult r = engine.parse(sms, LocalDateTime.of(2026, 12, 18, 10, 0), List.of(template)).orElseThrow();

        assertEquals("7002", r.accountTail());
        assertEquals("out", r.direction());
        assertEquals(0, new BigDecimal("1280.00").compareTo(r.amount()));
        assertEquals(0, new BigDecimal("5600.50").compareTo(r.balance()));
    }

    @Test
    void synthesizesIncomeSms() {
        String sms = "【演示银行C】您尾号7003的一卡通收入人民币2,000元，余额20,000元";

        TemplateSynthesizer.GeneratedTemplate generated =
                synthesizer.synthesize(sms, "", "演示银行C").orElseThrow();

        SmsTemplate template = new SmsTemplate(0L, generated.getName(), generated.getSenderKeyword(),
                generated.getPatternText(), generated.getGroups(), true, 0);
        SmsParseResult r = engine.parse(sms, LocalDateTime.of(2026, 6, 1, 10, 0), List.of(template)).orElseThrow();

        assertEquals("7003", r.accountTail());
        assertEquals("in", r.direction());
        assertEquals(0, new BigDecimal("2000").compareTo(r.amount()));
    }

    @Test
    void returnsEmptyWhenRequiredFieldMissing() {
        assertTrue(synthesizer.synthesize("账户发生变动，请留意", "", "").isEmpty());
        assertTrue(synthesizer.synthesize("", "", "").isEmpty());
    }
}
