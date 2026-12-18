package com.clashflow.cashflow.galaxy.service;

import com.clashflow.cashflow.cache.CacheService;
import com.clashflow.cashflow.galaxy.model.AccountMetric;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 现金流全景图：把账户指标聚合成 集团 → 公司 → 银行 → 账户 的关系网络，
 * 结果写入 Redis（短 TTL），允许30秒内的短暂延迟。
 */
@Service
public class GalaxyService {

    private final CashFlowQueries queries;
    private final CacheService cacheService;

    public GalaxyService(CashFlowQueries queries, CacheService cacheService) {
        this.queries = queries;
        this.cacheService = cacheService;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> overview(String period, LocalDate from, LocalDate to) {
        String key = "cashflow:v1:overview:" + period + ":" + from + ":" + to;
        Optional<Map> cached = cacheService.get(key, Map.class);
        if (cached.isPresent()) {
            return cached.get();
        }
        Map<String, Object> data = buildOverview(queries.accountMetrics(from, to));
        cacheService.put(key, data, Duration.ofSeconds(30));
        return data;
    }

    public static Map<String, Object> buildOverview(List<AccountMetric> metrics) {
        BigDecimal inflow = BigDecimal.ZERO, outflow = BigDecimal.ZERO, balance = BigDecimal.ZERO;
        for (AccountMetric m : metrics) {
            inflow = inflow.add(m.getInflow());
            outflow = outflow.add(m.getOutflow());
            balance = balance.add(m.getBalance() == null ? BigDecimal.ZERO : m.getBalance());
        }

        List<Map<String, Object>> nodes = new ArrayList<>();
        nodes.add(node("group_root", "演示集团", "group", balance.setScale(2, RoundingMode.HALF_UP)));
        List<Map<String, Object>> links = new ArrayList<>();
        Map<String, Map<String, Object>> companyMap = new LinkedHashMap<>();
        Map<String, Map<String, Object>> bankMap = new LinkedHashMap<>();

        for (AccountMetric m : metrics) {
            String tail = m.getTail() == null || m.getTail().isBlank() ? "未知尾号" : m.getTail();
            String company = m.getCompanyShort();
            String bank = m.getBankName();
            BigDecimal bal = m.getBalance() == null ? BigDecimal.ZERO : m.getBalance();

            String companyId = "company::" + company;
            String bankId = "bank::" + company + "::" + bank;
            String accountId = "acct::" + company + "::" + bank + "::" + tail;

            Map<String, Object> companyNode = companyMap.computeIfAbsent(companyId,
                    id -> node(id, company, "company", BigDecimal.ZERO));
            companyNode.put("balance", ((BigDecimal) companyNode.get("balance")).add(bal));
            Map<String, Object> bankNode = bankMap.computeIfAbsent(bankId,
                    id -> node(id, bank, "bank", BigDecimal.ZERO));
            bankNode.put("balance", ((BigDecimal) bankNode.get("balance")).add(bal));

            nodes.add(node(accountId, bank + " " + tail, "account", bal));
            if (m.getInflow().signum() > 0) {
                links.add(link(accountId, bankId, m.getInflow(), "in"));
            }
            if (m.getOutflow().signum() > 0) {
                links.add(link(bankId, accountId, m.getOutflow(), "out"));
            }
        }
        nodes.addAll(companyMap.values());
        nodes.addAll(bankMap.values());

        for (Map.Entry<String, Map<String, Object>> e : companyMap.entrySet()) {
            BigDecimal b = (BigDecimal) e.getValue().get("balance");
            links.add(link(e.getKey(), "group_root", maxOne(b.abs()), b.signum() >= 0 ? "in" : "out"));
        }
        for (Map.Entry<String, Map<String, Object>> e : bankMap.entrySet()) {
            String companyId = "company::" + e.getKey().split("::", 3)[1];
            BigDecimal b = (BigDecimal) e.getValue().get("balance");
            links.add(link(e.getKey(), companyId, maxOne(b.abs()), b.signum() >= 0 ? "in" : "out"));
        }

        List<AccountMetric> byAbsNet = new ArrayList<>(metrics);
        byAbsNet.sort(Comparator.comparing((AccountMetric m) -> m.getNet().abs())
                .thenComparingInt(AccountMetric::getTxCount).reversed());

        List<Map<String, Object>> surplus = metrics.stream()
                .filter(m -> m.getNet().signum() > 0)
                .sorted(Comparator.comparing(AccountMetric::getNet).reversed())
                .limit(10).map(GalaxyService::surplusView).collect(Collectors.toList());
        List<Map<String, Object>> deficit = metrics.stream()
                .filter(m -> m.getNet().signum() < 0)
                .sorted(Comparator.comparing(AccountMetric::getNet))
                .limit(10).map(GalaxyService::surplusView).collect(Collectors.toList());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("inflow", inflow.setScale(2, RoundingMode.HALF_UP));
        summary.put("outflow", outflow.setScale(2, RoundingMode.HALF_UP));
        summary.put("balance", balance.setScale(2, RoundingMode.HALF_UP));
        summary.put("gravity", inflow.subtract(outflow).setScale(2, RoundingMode.HALF_UP));

        Map<String, Object> hierarchy = new LinkedHashMap<>();
        hierarchy.put("group", "演示集团");
        hierarchy.put("company_count", companyMap.size());
        hierarchy.put("bank_count", (int) metrics.stream().map(AccountMetric::getBankName).distinct().count());
        hierarchy.put("account_count", metrics.size());

        Map<String, Object> alerts = new LinkedHashMap<>();
        alerts.put("account_changes", byAbsNet.stream().limit(10).map(m -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("tail", m.getTail());
            v.put("bank_name", m.getBankName());
            v.put("company_short", m.getCompanyShort());
            v.put("inflow", m.getInflow());
            v.put("outflow", m.getOutflow());
            v.put("net", m.getNet());
            v.put("tx_count", m.getTxCount());
            return v;
        }).toList());
        alerts.put("surplus_accounts", surplus);
        alerts.put("deficit_accounts", deficit);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("summary", summary);
        data.put("hierarchy", hierarchy);
        data.put("nodes", nodes);
        data.put("links", links);
        data.put("alerts", alerts);
        return data;
    }

    private static Map<String, Object> surplusView(AccountMetric m) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("tail", m.getTail());
        v.put("bank_name", m.getBankName());
        v.put("company_short", m.getCompanyShort());
        v.put("net", m.getNet());
        v.put("balance", m.getBalance());
        return v;
    }

    private static Map<String, Object> node(String id, String name, String category, BigDecimal balance) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("name", name);
        node.put("category", category);
        node.put("balance", balance);
        return node;
    }

    private static Map<String, Object> link(String source, String target, BigDecimal value, String direction) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("source", source);
        link.put("target", target);
        link.put("value", value);
        link.put("direction", direction);
        return link;
    }

    private static BigDecimal maxOne(BigDecimal value) {
        return value.compareTo(BigDecimal.ONE) >= 0 ? value : BigDecimal.ONE;
    }
}
