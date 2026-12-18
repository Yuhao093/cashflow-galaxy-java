package com.clashflow.cashflow;

import com.clashflow.cashflow.galaxy.model.AccountMetric;
import com.clashflow.cashflow.galaxy.service.GalaxyService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GalaxyServiceTest {

    private static AccountMetric metric(String tail, String bank, String company,
                                        String inflow, String outflow, String balance, int count) {
        AccountMetric m = new AccountMetric();
        m.setTail(tail);
        m.setBankName(bank);
        m.setCompanyShort(company);
        m.setInflow(new BigDecimal(inflow));
        m.setOutflow(new BigDecimal(outflow));
        m.setBalance(new BigDecimal(balance));
        m.setTxCount(count);
        return m;
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsOverviewGraphWithSummaryAndAlerts() {
        List<AccountMetric> metrics = List.of(
                metric("7001", "演示银行A", "演示公司1", "1000.00", "400.00", "5000.00", 3),
                metric("7002", "演示银行B", "演示公司1", "100.00", "800.00", "800.00", 5));

        Map<String, Object> overview = GalaxyService.buildOverview(metrics);

        Map<String, Object> summary = (Map<String, Object>) overview.get("summary");
        assertEquals(new BigDecimal("1100.00"), summary.get("inflow"));
        assertEquals(new BigDecimal("1200.00"), summary.get("outflow"));
        assertEquals(new BigDecimal("5800.00"), summary.get("balance"));
        assertEquals(new BigDecimal("-100.00"), summary.get("gravity"));

        Map<String, Object> hierarchy = (Map<String, Object>) overview.get("hierarchy");
        assertEquals(1, hierarchy.get("company_count"));
        assertEquals(2, hierarchy.get("bank_count"));
        assertEquals(2, hierarchy.get("account_count"));

        List<Map<String, Object>> nodes = (List<Map<String, Object>>) overview.get("nodes");
        assertTrue(nodes.stream().anyMatch(n -> "group_root".equals(n.get("id"))));
        assertTrue(nodes.stream().anyMatch(n -> "company::演示公司1".equals(n.get("id"))));
        assertTrue(nodes.stream().anyMatch(n -> "acct::演示公司1::演示银行A::7001".equals(n.get("id"))));

        Map<String, Object> alerts = (Map<String, Object>) overview.get("alerts");
        List<Map<String, Object>> surplus = (List<Map<String, Object>>) alerts.get("surplus_accounts");
        List<Map<String, Object>> deficit = (List<Map<String, Object>>) alerts.get("deficit_accounts");
        assertEquals(1, surplus.size());
        assertEquals("7001", surplus.get(0).get("tail"));
        assertEquals(1, deficit.size());
        assertEquals("7002", deficit.get(0).get("tail"));

        List<Map<String, Object>> links = (List<Map<String, Object>>) overview.get("links");
        assertFalse(links.isEmpty());
    }
}
