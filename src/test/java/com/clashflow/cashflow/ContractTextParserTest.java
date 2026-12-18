package com.clashflow.cashflow;

import com.clashflow.cashflow.contract.service.ContractTextParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ContractTextParserTest {

    private final ContractTextParser parser = new ContractTextParser();

    @Test
    void shouldExtractAmountsWithoutTreatingBankAccountAsMoney() {
        String text = """
                演示服务采购合同
                甲方：演示采购主体有限公司
                乙方：演示服务主体有限公司
                收款账号：1000000000000123
                合同总金额为人民币12,345.67元，甲方应于2026-12-31前支付首期款5,000.00元。
                """;

        Map<String, Object> info = parser.extractContractInfo(text);
        List<Map<String, Object>> candidates = parser.extractAmountCandidates(text);

        assertEquals("演示服务采购合同", info.get("title"));
        assertEquals("演示采购主体有限公司", info.get("party_a"));
        assertEquals("演示服务主体有限公司", info.get("party_b"));
        assertEquals("0123", info.get("part_b_account"));
        assertEquals(List.of(12345.67, 5000.0),
                candidates.stream().map(item -> ((Number) item.get("amount")).doubleValue()).toList());
        assertFalse(candidates.stream().anyMatch(item -> ((Number) item.get("amount")).doubleValue() > 1_000_000));
    }
}
