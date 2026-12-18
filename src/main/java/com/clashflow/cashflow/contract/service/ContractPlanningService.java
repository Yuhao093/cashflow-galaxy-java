package com.clashflow.cashflow.contract.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 付款计划、资金调度、闲置资金和投融资评估。
 * 计算口径迁移自原 Python database.py 对应查询函数。
 */
@Service
public class ContractPlanningService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final ContractQueryService queryService;

    public ContractPlanningService(JdbcTemplate jdbc, ContractQueryService queryService) {
        this.jdbc = jdbc;
        this.queryService = queryService;
    }

    public Map<String, Object> payablePlan(int remindDays, int horizonDays, double availableFunds) {
        int safeRemind = clamp(remindDays, 1, 60, 7);
        int safeHorizon = clamp(horizonDays, 1, 120, 30);
        Map<String, Object> suggestion = queryService.prioritySuggestions(availableFunds, safeHorizon);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) suggestion.get("rows");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = new LinkedHashMap<>((Map<String, Object>) suggestion.get("summary"));

        Map<String, PlanDateAgg> planMap = new LinkedHashMap<>();
        List<Map<String, Object>> reminders = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            String payDate = str(row.get("planned_pay_date"));
            if (payDate.isBlank()) payDate = "未设置";
            double amount = round2(num(row.get("amount")));
            double allocated = round2(num(row.get("recommended_pay_amount")));
            double shortage = round2(num(row.get("uncovered_amount")));
            int days = intValue(row.get("days_to_pay"));

            PlanDateAgg agg = planMap.computeIfAbsent(payDate, PlanDateAgg::new);
            agg.itemCount++;
            agg.plannedTotal += amount;
            agg.matchedTotal += allocated;
            agg.shortageTotal += shortage;
            if (Set.of("P0", "P1").contains(str(row.get("priority")))) agg.highPriorityCount++;

            if (days <= safeRemind) {
                String stage = days > 0 ? "DUE" : days == 0 ? "TODAY" : "OVERDUE";
                Map<String, Object> reminder = new LinkedHashMap<>();
                reminder.put("bill_id", intValue(row.get("bill_id")));
                reminder.put("contract_id", intValue(row.get("contract_id")));
                reminder.put("contract_title", str(row.get("contract_title")));
                reminder.put("supplier_name", str(row.get("supplier_name")));
                reminder.put("amount", amount);
                reminder.put("planned_pay_date", payDate);
                reminder.put("days_to_pay", days);
                reminder.put("priority", str(row.get("priority")));
                reminder.put("reminder_stage", stage);
                reminder.put("recommendation", "建议优先处理到期款项并复核可用资金。");
                reminders.add(reminder);
            }
        }

        List<Map<String, Object>> planRows = new ArrayList<>();
        for (PlanDateAgg agg : planMap.values()) planRows.add(agg.toMap());
        planRows.sort(Comparator.comparing(m -> str(m.get("plan_date"))));
        reminders.sort(Comparator
                .comparingInt((Map<String, Object> m) -> intValue(m.get("days_to_pay")))
                .thenComparing(m -> str(m.get("priority"))));

        summary.put("remind_days", safeRemind);
        summary.put("horizon_days", safeHorizon);
        summary.put("plan_date_count", planRows.size());
        summary.put("reminder_count", reminders.size());

        return Map.of(
                "rules", suggestion.get("rules"),
                "summary", summary,
                "plan_rows", planRows,
                "reminders", reminders);
    }

    public Map<String, Object> cashDispatch(int horizonWeeks, double dailyRequirement, double minReserveRatio) {
        int weeks = clamp(horizonWeeks, 4, 24, 12);
        double daily = Math.max(0, round2(dailyRequirement));
        double ratio = clamp(minReserveRatio, 0, 0.95, 0.3);
        int horizonDays = weeks * 7;
        LocalDate today = LocalDate.now();

        List<Map<String, Object>> obligations = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS contract_title, c.customer_name, c.party_b,
                       c.end_date AS contract_end_date, c.start_date AS contract_start_date,
                       a.id AS bill_id, a.amount, a.remark, a.bill_type, a.due_date,
                       a.lifecycle_status, a.is_finished, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE a.is_deleted = 0 AND c.is_deleted = 0
                  AND a.bill_type IN ('receivable', 'payable')
                """);

        double[] weeklyRecv = new double[weeks];
        double[] weeklyPay = new double[weeks];
        double delayedReceivable = 0, overduePayable = 0;
        List<Map<String, Object>> delayedRows = new ArrayList<>();

        for (Map<String, Object> row : obligations) {
            if (intValue(row.get("is_finished")) == 1) continue;
            String type = str(row.get("bill_type"));
            if (!"receivable".equals(type) && !"payable".equals(type)) continue;
            double amount = round2(num(row.get("amount")));
            if (amount <= 0) continue;

            LocalDate due = "payable".equals(type)
                    ? queryService.resolvePayableDueDate(row)
                    : receivableDue(row, today);
            long delta = ChronoUnit.DAYS.between(today, due);

            if ("receivable".equals(type) && delta < 0) {
                delayedReceivable += amount;
                if (delayedRows.size() < 20) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("contract_id", intValue(row.get("contract_id")));
                    item.put("contract_title", str(row.get("contract_title")));
                    item.put("customer_name", str(row.get("customer_name")));
                    item.put("amount", amount);
                    item.put("days_overdue", Math.abs(delta));
                    delayedRows.add(item);
                }
                continue;
            }
            if (delta > horizonDays - 1) continue;

            int weekIndex = delta < 0 ? 0 : (int) (delta / 7);
            if (weekIndex >= weeks) continue;
            if ("receivable".equals(type)) weeklyRecv[weekIndex] += amount;
            else {
                weeklyPay[weekIndex] += amount;
                if (delta < 0) overduePayable += amount;
            }
        }

        double openingBalance = queryService.latestTotalBalance();
        double weeklyReserveNeed = round2(daily * 7 * (1 + ratio));
        List<Map<String, Object>> forecast = new ArrayList<>();
        double running = openingBalance, maxGap = 0, totalRecv = 0, totalPay = 0;
        int riskyWeeks = 0;

        for (int i = 0; i < weeks; i++) {
            LocalDate start = today.plusDays(i * 7L);
            LocalDate end = start.plusDays(6);
            double recv = round2(weeklyRecv[i]);
            double pay = round2(weeklyPay[i]);
            double net = round2(recv - pay);
            running = round2(running + net);
            double gap = round2(Math.max(weeklyReserveNeed - running, 0));
            String risk = gap > 0 ? "high" : running <= weeklyReserveNeed * 1.15 ? "medium" : "low";
            if (!"low".equals(risk)) riskyWeeks++;
            maxGap = Math.max(maxGap, gap);
            totalRecv += recv;
            totalPay += pay;

            Map<String, Object> week = new LinkedHashMap<>();
            week.put("week_index", i + 1);
            week.put("label", "第" + (i + 1) + "周");
            week.put("start_date", start.toString());
            week.put("end_date", end.toString());
            week.put("receivable_expected", recv);
            week.put("payable_expected", pay);
            week.put("net_flow", net);
            week.put("projected_balance", running);
            week.put("reserve_need", weeklyReserveNeed);
            week.put("gap", gap);
            week.put("risk_level", risk);
            forecast.add(week);
        }

        final double totalPayableBase = totalPay;
        List<Map<String, Object>> peakWeeks = forecast.stream()
                .filter(w -> num(w.get("payable_expected")) > 0)
                .map(w -> {
                    Map<String, Object> peak = new LinkedHashMap<>();
                    peak.put("week_index", w.get("week_index"));
                    peak.put("label", w.get("label"));
                    peak.put("payable", w.get("payable_expected"));
                    peak.put("ratio", totalPayableBase > 0
                            ? round4(num(w.get("payable_expected")) / totalPayableBase) : 0);
                    return peak;
                })
                .sorted((a, b) -> Double.compare(num(b.get("payable")), num(a.get("payable"))))
                .limit(3)
                .toList();

        delayedRows.sort((a, b) -> {
            int c = Double.compare(num(b.get("amount")), num(a.get("amount")));
            return c != 0 ? c : Integer.compare(intValue(b.get("days_overdue")), intValue(a.get("days_overdue")));
        });
        List<Map<String, Object>> topDelayed = delayedRows.stream().limit(5).toList();

        List<Map<String, Object>> balances = companyBalances();
        double totalCompanyBalance = balances.stream().mapToDouble(m -> num(m.get("balance"))).sum();
        double avgBalance = round2(totalCompanyBalance / Math.max(1, balances.size()));
        List<Map<String, Object>> deficits = new ArrayList<>();
        List<Map<String, Object>> surpluses = new ArrayList<>();
        for (Map<String, Object> row : balances) {
            double bal = num(row.get("balance"));
            if (bal < avgBalance * 0.6) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("company_short", row.get("company_short"));
                d.put("need", round2(avgBalance * 0.9 - bal));
                deficits.add(d);
            } else if (bal > avgBalance * 1.15) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("company_short", row.get("company_short"));
                s.put("surplus", round2(bal - avgBalance));
                surpluses.add(s);
            }
        }
        deficits.sort((a, b) -> Double.compare(num(b.get("need")), num(a.get("need"))));
        surpluses.sort((a, b) -> Double.compare(num(b.get("surplus")), num(a.get("surplus"))));

        double transferNeed = round2(maxGap);
        List<Map<String, Object>> recommendations = new ArrayList<>();
        int di = 0, si = 0;
        while (di < deficits.size() && si < surpluses.size() && transferNeed > 0) {
            double need = num(deficits.get(di).get("need"));
            double supply = num(surpluses.get(si).get("surplus"));
            double amount = round2(Math.min(Math.min(need, supply), transferNeed));
            if (amount <= 0) break;
            Map<String, Object> transfer = new LinkedHashMap<>();
            transfer.put("from_company", surpluses.get(si).get("company_short"));
            transfer.put("to_company", deficits.get(di).get("company_short"));
            transfer.put("amount", amount);
            transfer.put("reason", "基于子公司余额余缺互补，优先覆盖未来12周资金缺口。");
            recommendations.add(transfer);

            deficits.get(di).put("need", round2(need - amount));
            surpluses.get(si).put("surplus", round2(supply - amount));
            transferNeed = round2(transferNeed - amount);
            if (num(deficits.get(di).get("need")) <= 0.01) di++;
            if (num(surpluses.get(si).get("surplus")) <= 0.01) si++;
        }

        double receivableBase = totalRecv + delayedReceivable;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("horizon_weeks", weeks);
        summary.put("opening_balance", openingBalance);
        summary.put("reserve_need_weekly", weeklyReserveNeed);
        summary.put("projected_max_gap", maxGap);
        summary.put("risky_weeks", riskyWeeks);
        summary.put("receivable_total_12w", round2(totalRecv));
        summary.put("payable_total_12w", round2(totalPay));
        summary.put("daily_requirement", daily);
        summary.put("min_reserve_ratio", round4(ratio));

        Map<String, Object> cause = new LinkedHashMap<>();
        cause.put("receivable_delay_amount", round2(delayedReceivable));
        cause.put("receivable_delay_ratio", receivableBase > 0 ? round4(delayedReceivable / receivableBase) : 0);
        cause.put("payable_concentration_ratio", peakWeeks.isEmpty() ? 0 : peakWeeks.get(0).get("ratio"));
        cause.put("overdue_payable_amount", round2(overduePayable));
        cause.put("top_delayed_receivables", topDelayed);
        cause.put("top_payable_peak_weeks", peakWeeks);

        Map<String, Object> transfer = new LinkedHashMap<>();
        transfer.put("company_balances", balances);
        transfer.put("recommendations", recommendations);
        transfer.put("uncovered_gap", Math.max(transferNeed, 0));
        transfer.put("avg_company_balance", avgBalance);

        return Map.of("summary", summary, "forecast_weeks", forecast,
                "cause_analysis", cause, "transfer_suggestions", transfer);
    }

    public Map<String, Object> idleFunds(int lookbackDays, int reserveDays,
                                         double minIdleBalance, double annualYieldRate) {
        int lookback = clamp(lookbackDays, 7, 120, 30);
        int reserve = clamp(reserveDays, 1, 30, 7);
        double minIdle = Math.max(0, round2(minIdleBalance));
        double yield = clamp(annualYieldRate, 0, 0.2, 0.018);
        LocalDate since = LocalDate.now().minusDays(lookback);

        List<Map<String, Object>> latest = jdbc.queryForList("""
                SELECT s.account_tail, s.bank_name, s.balance, s.tx_date,
                       COALESCE(NULLIF(a.company_short, ''), '未映射公司') AS company_short,
                       COALESCE(NULLIF(a.company_full, ''), '未映射公司') AS company_full
                FROM sms_records s
                INNER JOIN (
                    SELECT account_tail, MAX(id) AS max_id FROM sms_records
                    WHERE account_tail IS NOT NULL AND account_tail <> ''
                    GROUP BY account_tail
                ) m ON m.max_id = s.id
                LEFT JOIN accounts a ON a.tail = s.account_tail
                ORDER BY s.balance DESC
                """);

        List<Map<String, Object>> flows = jdbc.queryForList("""
                SELECT account_tail, COUNT(*) AS tx_count,
                       SUM(CASE WHEN direction='in' THEN COALESCE(amount,0) ELSE 0 END) AS inflow_total,
                       SUM(CASE WHEN direction='out' THEN COALESCE(amount,0) ELSE 0 END) AS outflow_total,
                       MAX(tx_date) AS last_tx_date
                FROM sms_records
                WHERE tx_date >= ?
                GROUP BY account_tail
                """, since);
        Map<String, Map<String, Object>> flowMap = new LinkedHashMap<>();
        for (Map<String, Object> row : flows) flowMap.put(str(row.get("account_tail")), row);

        List<Map<String, Object>> accounts = new ArrayList<>();
        Map<String, CompanyIdleAgg> companies = new LinkedHashMap<>();
        double totalBalance = 0, totalIdle = 0;
        int idleCount = 0;

        for (Map<String, Object> row : latest) {
            String tail = str(row.get("account_tail"));
            if (tail.isBlank()) continue;
            double balance = round2(num(row.get("balance")));
            Map<String, Object> flow = flowMap.getOrDefault(tail, Map.of());
            int txCount = intValue(flow.get("tx_count"));
            double inflow = round2(num(flow.get("inflow_total")));
            double outflow = round2(num(flow.get("outflow_total")));
            double avgOutflow = round2(outflow / lookback);
            double reserveNeed = round2(avgOutflow * reserve);
            double idleAmount = round2(Math.max(balance - reserveNeed, 0));
            double idleRatio = balance > 0 ? round4(idleAmount / balance) : 0;
            double frequency = round4((double) txCount / lookback);
            boolean idle = balance >= minIdle && idleAmount > 0 && idleRatio >= 0.2 && frequency <= 1.5;
            if (idle) {
                idleCount++;
                totalIdle += idleAmount;
            }
            totalBalance += balance;

            String company = str(row.get("company_short"));
            CompanyIdleAgg agg = companies.computeIfAbsent(company,
                    k -> new CompanyIdleAgg(company, str(row.get("company_full"))));
            agg.accountCount++;
            agg.balance += balance;
            agg.outflow += outflow;
            if (idle) agg.idle += idleAmount;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("account_tail", tail);
            item.put("bank_name", str(row.get("bank_name")));
            item.put("company_short", company);
            item.put("balance", balance);
            item.put("tx_count", txCount);
            item.put("inflow_total", inflow);
            item.put("outflow_total", outflow);
            item.put("avg_daily_outflow", avgOutflow);
            item.put("reserve_need", reserveNeed);
            item.put("idle_amount", idleAmount);
            item.put("idle_ratio", idleRatio);
            item.put("movement_frequency", frequency);
            item.put("is_idle", idle);
            item.put("last_tx_date", dateValue(flow.get("last_tx_date"), row.get("tx_date")));
            accounts.add(item);
        }

        accounts.sort((a, b) -> {
            int c = Boolean.compare(Boolean.TRUE.equals(b.get("is_idle")), Boolean.TRUE.equals(a.get("is_idle")));
            if (c != 0) return c;
            c = Double.compare(num(b.get("idle_amount")), num(a.get("idle_amount")));
            return c != 0 ? c : Double.compare(num(b.get("balance")), num(a.get("balance")));
        });
        List<Map<String, Object>> idleAccounts = accounts.stream()
                .filter(a -> Boolean.TRUE.equals(a.get("is_idle"))).toList();

        List<Map<String, Object>> suggestions = new ArrayList<>();
        for (Map<String, Object> row : idleAccounts.stream().limit(12).toList()) {
            double idleAmount = num(row.get("idle_amount"));
            double movement = num(row.get("movement_frequency"));
            double idleRatio = num(row.get("idle_ratio"));
            String product, liquidity;
            double rate;
            if (movement <= 0.3 && idleRatio >= 0.6) {
                product = "7天通知存款"; liquidity = "T+7"; rate = Math.max(yield, 0.02);
            } else if (movement <= 0.8) {
                product = "协定存款"; liquidity = "T+1"; rate = Math.max(yield, 0.018);
            } else {
                product = "货币基金/现金管理类"; liquidity = "T+0"; rate = Math.max(yield * 0.8, 0.012);
            }
            Map<String, Object> suggestion = new LinkedHashMap<>();
            suggestion.put("account_tail", row.get("account_tail"));
            suggestion.put("company_short", row.get("company_short"));
            suggestion.put("bank_name", row.get("bank_name"));
            suggestion.put("idle_amount", idleAmount);
            suggestion.put("product", product);
            suggestion.put("liquidity", liquidity);
            suggestion.put("annual_rate_hint", round4(rate));
            suggestion.put("expected_annual_income", round2(idleAmount * rate));
            suggestion.put("reason", "结合账户近期开支频率与闲置比例，匹配流动性和收益平衡方案。");
            suggestions.add(suggestion);
        }

        List<Map<String, Object>> companyRows = new ArrayList<>();
        for (CompanyIdleAgg agg : companies.values()) {
            double reserveNeed = round2((agg.outflow / lookback) * reserve);
            double balance = round2(agg.balance);
            double idleTotal = round2(agg.idle);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("company_short", agg.company);
            row.put("account_count", agg.accountCount);
            row.put("balance_total", balance);
            row.put("idle_amount_total", idleTotal);
            row.put("reserve_need", reserveNeed);
            row.put("surplus", round2(Math.max(balance - reserveNeed, 0)));
            row.put("gap", round2(Math.max(reserveNeed - balance, 0)));
            companyRows.add(row);
        }
        companyRows.sort((a, b) -> Double.compare(num(b.get("balance_total")), num(a.get("balance_total"))));

        List<Map<String, Object>> sources = new ArrayList<>();
        companyRows.stream().filter(r -> num(r.get("surplus")) > 0)
                .sorted((a, b) -> Double.compare(num(b.get("surplus")), num(a.get("surplus"))))
                .forEach(r -> sources.add(new LinkedHashMap<>(r)));
        List<Map<String, Object>> targets = new ArrayList<>();
        companyRows.stream().filter(r -> num(r.get("gap")) > 0)
                .sorted((a, b) -> Double.compare(num(b.get("gap")), num(a.get("gap"))))
                .forEach(r -> targets.add(new LinkedHashMap<>(r)));

        List<Map<String, Object>> poolPlans = new ArrayList<>();
        int si = 0, ti = 0;
        while (si < sources.size() && ti < targets.size()) {
            double supply = num(sources.get(si).get("surplus"));
            double need = num(targets.get(ti).get("gap"));
            double amount = round2(Math.min(supply, need));
            if (amount <= 0) break;
            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("from_company", sources.get(si).get("company_short"));
            plan.put("to_company", targets.get(ti).get("company_short"));
            plan.put("amount", amount);
            plan.put("reason", "建议通过现金池归集降低内部资金沉淀并覆盖缺口。");
            poolPlans.add(plan);
            sources.get(si).put("surplus", round2(supply - amount));
            targets.get(ti).put("gap", round2(need - amount));
            if (num(sources.get(si).get("surplus")) <= 0.01) si++;
            if (num(targets.get(ti).get("gap")) <= 0.01) ti++;
        }
        double poolAmount = poolPlans.stream().mapToDouble(p -> num(p.get("amount"))).sum();
        double remainingGap = targets.subList(ti, targets.size()).stream()
                .mapToDouble(t -> num(t.get("gap"))).sum();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("lookback_days", lookback);
        summary.put("reserve_days", reserve);
        summary.put("min_idle_balance", minIdle);
        summary.put("annual_yield_rate", round4(yield));
        summary.put("total_balance", round2(totalBalance));
        summary.put("idle_funds_total", round2(totalIdle));
        summary.put("idle_account_count", idleCount);
        summary.put("idle_ratio", totalBalance > 0 ? round4(totalIdle / totalBalance) : 0);
        summary.put("potential_annual_income", round2(totalIdle * yield));

        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("company_rows", companyRows);
        pool.put("pool_plans", poolPlans);
        pool.put("total_pool_amount", round2(poolAmount));
        pool.put("remaining_gap", round2(Math.max(remainingGap, 0)));

        return Map.of("summary", summary,
                "idle_accounts", idleAccounts.stream().limit(50).toList(),
                "short_term_suggestions", suggestions,
                "cash_pool_support", pool);
    }

    public Map<String, Object> investmentAssessment(int horizonWeeks, double dailyRequirement, double minReserveRatio) {
        int weeks = clamp(horizonWeeks, 4, 24, 12);
        double daily = Math.max(0, round2(dailyRequirement));
        double ratio = clamp(minReserveRatio, 0, 0.95, 0.3);
        int horizonDays = weeks * 7;
        LocalDate today = LocalDate.now();

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS project_name, c.project_name AS project_category,
                       c.party_a AS investor, c.customer_name AS project_owner, c.start_date, c.end_date,
                       c.category, a.id AS bill_id, a.amount AS investment_amount,
                       a.due_date AS expected_recovery_date, a.remark, a.lifecycle_status,
                       a.is_finished, a.finish_time, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE c.is_deleted = 0 AND a.is_deleted = 0 AND a.bill_type = 'receivable'
                  AND c.lifecycle_status = 'active'
                """);

        double scale = 0;
        int active = 0, completed = 0;
        List<Map<String, Object>> projects = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (intValue(row.get("is_finished")) == 1) {
                completed++;
                continue;
            }
            double amount = round2(num(row.get("investment_amount")));
            if (amount <= 0) continue;
            active++;
            scale += amount;
            LocalDate due = parseDate(row.get("expected_recovery_date"));
            if (due == null) due = parseDate(row.get("end_date"));
            if (due == null) {
                LocalDateTime created = dateTime(row.get("create_datetime"));
                due = (created != null ? created.toLocalDate() : today).plusDays(365);
            }
            long days = ChronoUnit.DAYS.between(today, due);
            Map<String, Object> project = new LinkedHashMap<>();
            project.put("contract_id", intValue(row.get("contract_id")));
            project.put("project_name", str(row.get("project_name")));
            project.put("project_category", str(row.get("project_category")));
            project.put("investor", str(row.get("investor")));
            project.put("project_owner", str(row.get("project_owner")));
            project.put("investment_amount", amount);
            project.put("expected_recovery_date", due.toString());
            project.put("days_to_recovery", days);
            project.put("recovery_period_years", round2(days / 365.0));
            project.put("start_date", dateValue(row.get("start_date")));
            project.put("end_date", dateValue(row.get("end_date")));
            projects.add(project);
        }

        double available = queryService.latestTotalBalance();
        double matchRatio = scale > 0 ? round4(available / scale) : 0;
        String status = matchRatio >= 0.8 ? "healthy" : matchRatio >= 0.5 ? "warning" : "critical";
        double fundingGap = round2(Math.max(scale - available, 0));
        double avgPeriod = projects.stream().mapToDouble(p -> num(p.get("recovery_period_years"))).average().orElse(0);
        avgPeriod = round2(avgPeriod);
        double irr = avgPeriod > 0 ? round4(1.0 / avgPeriod) : 0;

        double[] weeklyIn = new double[weeks];
        double[] weeklyOut = new double[weeks];
        for (Map<String, Object> p : projects) {
            long days = intValue(p.get("days_to_recovery"));
            if (days > horizonDays - 1) continue;
            int idx = days < 0 ? 0 : (int) (days / 7);
            if (idx < weeks) weeklyIn[idx] += round2(num(p.get("investment_amount")) * 0.5);
        }

        List<Map<String, Object>> payables = jdbc.queryForList("""
                SELECT a.amount, a.remark, a.bill_type, a.due_date, a.lifecycle_status, a.create_datetime,
                       c.start_date AS contract_start_date, c.end_date
                FROM amount a INNER JOIN contract c ON c.id=a.contract_id
                WHERE a.is_deleted=0 AND c.is_deleted=0 AND a.bill_type='payable' AND a.is_finished=0
                """);
        for (Map<String, Object> row : payables) {
            double amount = round2(num(row.get("amount")));
            if (amount <= 0) continue;
            LocalDate due = queryService.resolvePayableDueDate(row);
            long days = ChronoUnit.DAYS.between(today, due);
            if (days > horizonDays - 1) continue;
            int idx = days < 0 ? 0 : (int) (days / 7);
            if (idx < weeks) weeklyOut[idx] += amount;
        }

        double reserveNeed = round2(daily * 7 * (1 + ratio));
        double running = available, maxGap = 0, totalIn = 0, totalOut = 0;
        int pressureWeeks = 0;
        List<Map<String, Object>> forecast = new ArrayList<>();
        for (int i = 0; i < weeks; i++) {
            LocalDate start = today.plusDays(i * 7L), end = start.plusDays(6);
            double in = round2(weeklyIn[i]), out = round2(weeklyOut[i]), net = round2(in - out);
            running = round2(running + net);
            double gap = round2(Math.max(reserveNeed - running, 0));
            String level = gap > 0 ? "high" : running <= reserveNeed * 1.15 ? "medium" : "low";
            if (!"low".equals(level)) pressureWeeks++;
            maxGap = Math.max(maxGap, gap);
            totalIn += in;
            totalOut += out;

            Map<String, Object> week = new LinkedHashMap<>();
            week.put("week_index", i + 1);
            week.put("label", "第" + (i + 1) + "周");
            week.put("start_date", start.toString());
            week.put("end_date", end.toString());
            week.put("investment_inflow", in);
            week.put("operational_outflow", out);
            week.put("net_flow", net);
            week.put("projected_balance", running);
            week.put("pressure_level", level);
            week.put("gap", gap);
            forecast.add(week);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total_investment_scale", round2(scale));
        summary.put("active_investment_count", active);
        summary.put("completed_investment_count", completed);
        summary.put("total_available_funds", available);
        summary.put("funding_gap", fundingGap);
        summary.put("scale_match_ratio", matchRatio);
        summary.put("scale_status", status);

        Map<String, Object> match = new LinkedHashMap<>();
        match.put("status", status);
        match.put("recommendation", "healthy".equals(status)
                ? "投资规模与现有资金匹配度较好，可支持现有投资规划。"
                : "需关注资金缺口，建议评估融资需求。");
        Map<String, Object> scaleAnalysis = new LinkedHashMap<>();
        scaleAnalysis.put("investment_projects", projects);
        scaleAnalysis.put("match_assessment", match);

        Map<String, Object> recovery = new LinkedHashMap<>();
        recovery.put("avg_recovery_period_years", avgPeriod);
        recovery.put("estimated_irr", irr);
        recovery.put("weighted_recovery_date", today.plusDays((long) (avgPeriod * 365)).toString());

        Map<String, Object> pressure = new LinkedHashMap<>();
        pressure.put("horizon_weeks", weeks);
        pressure.put("opening_balance", available);
        pressure.put("reserve_need_weekly", reserveNeed);
        pressure.put("max_pressure_gap", maxGap);
        pressure.put("pressure_weeks", pressureWeeks);
        pressure.put("total_investment_inflow_12w", round2(totalIn));
        pressure.put("total_operational_outflow_12w", round2(totalOut));
        pressure.put("forecast_weeks", forecast);

        return Map.of("summary", summary, "scale_analysis", scaleAnalysis,
                "recovery_analysis", recovery, "cash_flow_pressure", pressure);
    }

    private List<Map<String, Object>> companyBalances() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT a.company_short AS company_short,
                       SUM(COALESCE(t.balance,0)) AS total_balance,
                       COUNT(*) AS account_count
                FROM sms_records t
                INNER JOIN (
                    SELECT account_tail, MAX(id) AS max_id FROM sms_records
                    WHERE account_tail IS NOT NULL AND account_tail <> ''
                    GROUP BY account_tail
                ) m ON m.max_id=t.id
                INNER JOIN accounts a ON a.tail=t.account_tail
                WHERE a.company_short IS NOT NULL AND a.company_short <> ''
                GROUP BY a.company_short
                ORDER BY total_balance DESC
                """);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("company_short", str(row.get("company_short")));
            item.put("balance", round2(num(row.get("total_balance"))));
            item.put("account_count", intValue(row.get("account_count")));
            result.add(item);
        }
        return result;
    }

    private LocalDate receivableDue(Map<String, Object> row, LocalDate today) {
        LocalDate due = parseDate(row.get("due_date"));
        if (due == null) due = parseDate(row.get("contract_end_date"));
        if (due == null) {
            LocalDateTime created = dateTime(row.get("create_datetime"));
            due = (created != null ? created.toLocalDate() : today).plusDays(30);
        }
        return due;
    }

    private LocalDate parseDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d;
        if (value instanceof java.sql.Date d) return d.toLocalDate();
        if (value instanceof LocalDateTime dt) return dt.toLocalDate();
        String text = String.valueOf(value).trim();
        if (text.length() < 10) return null;
        try { return LocalDate.parse(text.substring(0, 10)); }
        catch (Exception e) { return null; }
    }

    private LocalDateTime dateTime(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime dt) return dt;
        if (value instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        String text = String.valueOf(value).trim().replace('T', ' ');
        try { return LocalDateTime.parse(text.substring(0, 19), DATE_TIME); }
        catch (Exception e) {
            LocalDate d = parseDate(text);
            return d == null ? null : d.atStartOfDay();
        }
    }

    private String dateValue(Object... fallbacks) {
        for (Object value : fallbacks) {
            LocalDate date = parseDate(value);
            if (date != null) return date.toString();
        }
        return null;
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private double num(Object value) {
        if (value instanceof Boolean b) return b ? 1 : 0;
        if (value instanceof Number n) return n.doubleValue();
        if (value == null) return 0;
        try { return Double.parseDouble(String.valueOf(value)); }
        catch (Exception e) { return 0; }
    }

    private int intValue(Object value) {
        return (int) Math.round(num(value));
    }

    private int clamp(int value, int min, int max, int fallback) {
        if (value <= 0) value = fallback;
        return Math.max(min, Math.min(max, value));
    }

    private double clamp(double value, double min, double max, double fallback) {
        if (Double.isNaN(value)) value = fallback;
        return Math.max(min, Math.min(max, value));
    }

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private double round4(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }

    private static final class PlanDateAgg {
        private final String date;
        private int itemCount;
        private double plannedTotal, matchedTotal, shortageTotal;
        private int highPriorityCount;

        private PlanDateAgg(String date) { this.date = date; }

        private Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("plan_date", date);
            map.put("item_count", itemCount);
            map.put("planned_total", round2(plannedTotal));
            map.put("matched_total", round2(matchedTotal));
            map.put("shortage_total", round2(shortageTotal));
            map.put("high_priority_count", highPriorityCount);
            return map;
        }

        private static double round2(double v) {
            return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
        }
    }

    private static final class CompanyIdleAgg {
        private final String company;
        private final String fullName;
        private int accountCount;
        private double balance, idle, outflow;

        private CompanyIdleAgg(String company, String fullName) {
            this.company = company;
            this.fullName = fullName;
        }
    }
}
