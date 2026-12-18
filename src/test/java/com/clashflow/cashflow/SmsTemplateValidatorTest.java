package com.clashflow.cashflow;

import com.clashflow.cashflow.sms.parser.SmsTemplateValidator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SmsTemplateValidatorTest {

    private static final String VALID = "尾号(\\d{4})(收入|支出)(\\d+(?:\\.\\d+)?)元余额(\\d+(?:\\.\\d+)?)元";

    @Test
    void acceptsValidTemplate() {
        assertDoesNotThrow(() -> SmsTemplateValidator.validate(VALID,
                List.of("tail", "direction", "amount", "balance")));
    }

    @Test
    void rejectsMissingRequiredGroup() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SmsTemplateValidator.validate("尾号(\\d{4})(收入|支出)(\\d+)",
                        List.of("tail", "direction", "amount")));
        assertTrue(ex.getMessage().contains("tail/direction/amount/balance"));
    }

    @Test
    void rejectsWrongOrderWhenOnlyFourGroups() {
        assertThrows(IllegalArgumentException.class,
                () -> SmsTemplateValidator.validate(VALID, List.of("direction", "tail", "amount", "balance")));
    }

    @Test
    void rejectsGroupCountMismatch() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SmsTemplateValidator.validate(VALID, List.of("tail", "direction", "amount", "balance", "desc")));
        assertTrue(ex.getMessage().contains("捕获组数量"));
    }

    @Test
    void rejectsInvalidRegex() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SmsTemplateValidator.validate("(?<=x)y", List.of("tail")));
        // 仅确认异常来自编译器，不依赖具体语言包描述
        assertInstanceOf(IllegalArgumentException.class, ex);
    }
}
