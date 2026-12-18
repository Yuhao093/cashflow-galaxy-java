package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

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
 * 合同关联监控、短信账单候选匹配和人工确认。
 * 迁移自 Python query_contract_alerts_monitor 与 match monitor 系列函数。
 */
@Service
public class ContractMonitorService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final ContractQueryService queryService;

    public ContractMonitorService(JdbcTemplate jdbc, ContractQueryService queryService) {
        this.jdbc = jdbc;
        this.queryService = queryService;
    }

    public Map<String, Object> alerts(int horizonDays, double dailyRequirement, double minReserveRatio) {
        int horizon = clamp(horizonDays, 1, 60, 7);
        double daily = Math.max(0, round2(dailyRequirement));
        double reserveRatio = clamp(minReserveRatio, 0, 0.95, 0.3);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT a.id, a.contract_id, a.amount, a.remark, a.bill_type, a.create_datetime,
                       c.title AS contract_title,
                       COALESCE(mx.matched_amount, 0) AS matched_amount
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                LEFT JOIN (
                    SELECT mr.bill_id, SUM(COALESCE(s.amount, 0)) AS matched_amount
                    FROM message_relation mr
                    LEFT JOIN sms_records s ON s.id = mr.message_id
                    WHERE COALESCE(mr.status, 1) = 1
                    GROUP BY mr.bill_id
                ) mx ON mx.bill_id = a.id
                WHERE a.is_deleted = 0 AND c.is_deleted = 0
                ORDER BY a.id DESC
                """);

        List<Map<String, Object>> alerts = new ArrayList<>();
        double payableDueTotal = 0, receivableDueTotal = 0;
        int highRiskCount = 0;
        LocalDate today = LocalDate.now();

        for (Map<String, Object> row : rows) {
            double expected = round2(num(row.get("amount")));
            double matched = round2(num(row.get("matched_amount")));
            double pending = round2(Math.max(expected - matched, 0));
            if (pending <= 0) continue;

            String direction = guessDirection(str(row.get("remark")), str(row.get("bill_type")));
            int dueInDays = safeDueDays(row.get("create_datetime"), today, 30);
            boolean dueSoon = dueInDays <= horizon;
            boolean overdue = dueInDays < 0;
            String priority = "-";
            String level;
            boolean reminderNeeded;

            if ("payable".equals(direction)) {
                priority = guessPayablePriority(str(row.get("remark")), pending);
                if (overdue || dueInDays <= 1 || Set.of("P0", "P1").contains(priority)) level = "high";
                else if (dueInDays <= 3) level = "medium";
                else level = "low";
                reminderNeeded = dueSoon || Set.of("P0", "P1").contains(priority);
                if (dueSoon) payableDueTotal += pending;
            } else if ("receivable".equals(direction)) {
                if (overdue || dueInDays <= 0) level = "high";
                else if (dueInDays <= 3) level = "medium";
                else level = "low";
                reminderNeeded = dueSoon;
                if (dueSoon) receivableDueTotal += pending;
            } else {
                level = dueSoon ? "medium" : "low";
                reminderNeeded = dueSoon;
            }

            if ("high".equals(level)) highRiskCount++;
            if (!dueSoon && !("payable".equals(direction) && Set.of("P0", "P1").contains(priority))) continue;

            Map<String, Object> alert = new LinkedHashMap<>();
            alert.put("bill_id", intValue(row.get("id")));
            alert.put("contract_id", intValue(row.get("contract_id")));
            alert.put("contract_title", str(row.get("contract_title")));
            alert.put("direction", direction);
            alert.put("priority", priority);
            alert.put("pending_amount", pending);
            alert.put("due_date", null);
            alert.put("due_in_days", dueInDays);
            alert.put("alert_level", level);
            alert.put("reminder_needed", reminderNeeded);
            alert.put("reminder_stage", "receivable".equals(direction) ? "DUE" : "PAY");
            alert.put("owner_name", "财务负责人");
            alert.put("remark", str(row.get("remark")));
            alert.put("recommendation", "建议尽快处理合同条款关联款项。");
            alerts.add(alert);
        }

        alerts.sort(Comparator
                .comparingInt((Map<String, Object> m) -> levelOrder(str(m.get("alert_level"))))
                .thenComparingInt(m -> intValue(m.get("due_in_days")))
                .thenComparing((a, b) -> Double.compare(num(b.get("pending_amount")), num(a.get("pending_amount")))));

        List<Map<String, Object>> accounts = latestAccounts();
        double totalBalance = queryService.latestTotalBalance();
        double reserveNeed = round2(daily * (1 + reserveRatio));
        double dispatchGap = round2(Math.max(payableDueTotal + reserveNeed - totalBalance, 0));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("alert_count", alerts.size());
        summary.put("high_risk_count", highRiskCount);
        summary.put("payable_due_total", round2(payableDueTotal));
        summary.put("receivable_due_total", round2(receivableDueTotal));
        summary.put("total_balance", totalBalance);
        summary.put("reserve_need", reserveNeed);
        summary.put("dispatch_gap", dispatchGap);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("horizon_days", horizon);
        result.put("daily_requirement", daily);
        result.put("min_reserve_ratio", round2(reserveRatio));
        result.put("summary", summary);
        result.put("accounts", accounts);
        result.put("alerts", alerts);
        return result;
    }

    public Map<String, Object> smsCandidates(int limit, int offset, double amountTolerance) {
        int safeLimit = clamp(limit, 1, 200, 20);
        int safeOffset = Math.max(0, offset);
        double tolerance = Math.max(0, amountTolerance);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sms_records s
                WHERE NOT EXISTS (
                    SELECT 1 FROM message_relation mr
                    WHERE mr.message_id = s.id AND COALESCE(mr.status, 1) = 1
                )
                """, Integer.class);

        List<Map<String, Object>> smsRows = jdbc.queryForList("""
                SELECT s.id, s.bank_name, s.account_tail, s.direction, s.amount,
                       s.tx_date, s.description, s.created_at
                FROM sms_records s
                WHERE NOT EXISTS (
                    SELECT 1 FROM message_relation mr
                    WHERE mr.message_id = s.id AND COALESCE(mr.status, 1) = 1
                )
                ORDER BY s.tx_date DESC, s.id DESC
                LIMIT ? OFFSET ?
                """, safeLimit, safeOffset);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> sms : smsRows) {
            double smsAmount = round2(num(sms.get("amount")));
            String smsDirection = str(sms.get("direction"));
            String expectedDirection = "in".equals(smsDirection) ? "receivable" : "payable";
            String tail = digits(sms.get("account_tail"));

            List<Map<String, Object>> candidates = jdbc.queryForList("""
                    SELECT a.id AS bill_id, a.contract_id, a.amount, a.remark, a.bill_type,
                           a.create_datetime, c.title AS contract_title, c.part_b_account
                    FROM amount a
                    INNER JOIN contract c ON c.id = a.contract_id
                    WHERE a.is_deleted = 0 AND c.is_deleted = 0
                      AND ABS(COALESCE(a.amount, 0) - ?) <= ?
                      AND NOT EXISTS (
                          SELECT 1 FROM message_relation mr
                          WHERE mr.bill_id = a.id AND COALESCE(mr.status, 1) = 1
                      )
                    ORDER BY a.id DESC
                    """, smsAmount, tolerance);

            List<Map<String, Object>> normalized = new ArrayList<>();
            for (Map<String, Object> item : candidates) {
                String direction = guessDirection(str(item.get("remark")), str(item.get("bill_type")));
                if (!"unknown".equals(direction) && !expectedDirection.equals(direction)) continue;
                if ("in".equals(smsDirection) && !tail.isEmpty()) {
                    String accountDigits = digits(item.get("part_b_account"));
                    if (!accountDigits.isEmpty() && !accountDigits.endsWith(tail)) continue;
                }

                Map<String, Object> candidate = new LinkedHashMap<>();
                candidate.put("bill_id", intValue(item.get("bill_id")));
                candidate.put("contract_id", intValue(item.get("contract_id")));
                candidate.put("contract_title", str(item.get("contract_title")));
                candidate.put("part_b_account", str(item.get("part_b_account")));
                candidate.put("amount", round2(num(item.get("amount"))));
                candidate.put("remark", str(item.get("remark")));
                candidate.put("direction", direction);
                candidate.put("create_datetime", dateTimeValue(item.get("create_datetime")));
                normalized.add(candidate);
            }

            Map<String, Object> smsPayload = new LinkedHashMap<>();
            smsPayload.put("id", intValue(sms.get("id")));
            smsPayload.put("bank_name", str(sms.get("bank_name")));
            smsPayload.put("account_tail", str(sms.get("account_tail")));
            smsPayload.put("direction", smsDirection);
            smsPayload.put("amount", smsAmount);
            smsPayload.put("tx_date", dateValue(sms.get("tx_date")));
            smsPayload.put("description", str(sms.get("description")));
            smsPayload.put("created_at", dateTimeValue(sms.get("created_at")));

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sms", smsPayload);
            row.put("candidate_count", normalized.size());
            row.put("candidates", normalized);
            rows.add(row);
        }

        return page(total == null ? 0 : total, rows, safeLimit, safeOffset);
    }

    public Map<String, Object> billCandidates(int limit, int offset, double amountTolerance) {
        int safeLimit = clamp(limit, 1, 200, 20);
        int safeOffset = Math.max(0, offset);
        double tolerance = Math.max(0, amountTolerance);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM amount a INNER JOIN contract c ON c.id = a.contract_id
                WHERE a.is_deleted = 0 AND c.is_deleted = 0
                  AND NOT EXISTS (
                      SELECT 1 FROM message_relation mr
                      WHERE mr.bill_id = a.id AND COALESCE(mr.status, 1) = 1
                  )
                """, Integer.class);

        List<Map<String, Object>> bills = jdbc.queryForList("""
                SELECT a.id AS bill_id, a.contract_id, a.amount, a.remark, a.bill_type,
                       a.due_date, a.lifecycle_status, a.create_datetime,
                       c.title AS contract_title, c.part_b_account
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE a.is_deleted = 0 AND c.is_deleted = 0
                  AND NOT EXISTS (
                      SELECT 1 FROM message_relation mr
                      WHERE mr.bill_id = a.id AND COALESCE(mr.status, 1) = 1
                  )
                ORDER BY COALESCE(a.due_date, DATE_ADD(CURDATE(), INTERVAL 3650 DAY)) ASC, a.id DESC
                LIMIT ? OFFSET ?
                """, safeLimit, safeOffset);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> bill : bills) {
            double billAmount = round2(num(bill.get("amount")));
            String billDirection = guessDirection(str(bill.get("remark")), str(bill.get("bill_type")));
            String tail = digits(bill.get("part_b_account"));

            List<Map<String, Object>> smsRows = jdbc.queryForList("""
                    SELECT s.id, s.bank_name, s.account_tail, s.direction, s.amount,
                           s.tx_date, s.description, s.created_at
                    FROM sms_records s
                    WHERE NOT EXISTS (
                        SELECT 1 FROM message_relation mr
                        WHERE mr.message_id = s.id AND COALESCE(mr.status, 1) = 1
                    )
                      AND ABS(COALESCE(s.amount, 0) - ?) <= ?
                    ORDER BY s.tx_date DESC, s.id DESC
                    LIMIT 30
                    """, billAmount, tolerance);

            List<Map<String, Object>> candidates = new ArrayList<>();
            for (Map<String, Object> sms : smsRows) {
                String smsDirection = str(sms.get("direction"));
                if ("receivable".equals(billDirection) && !"in".equals(smsDirection)) continue;
                if ("payable".equals(billDirection) && !"out".equals(smsDirection)) continue;
                if ("receivable".equals(billDirection) && !tail.isEmpty()) {
                    String smsTail = digits(sms.get("account_tail"));
                    if (!smsTail.isEmpty() && !tail.endsWith(smsTail)) continue;
                }

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", intValue(sms.get("id")));
                item.put("bank_name", str(sms.get("bank_name")));
                item.put("account_tail", str(sms.get("account_tail")));
                item.put("direction", smsDirection);
                item.put("amount", round2(num(sms.get("amount"))));
                item.put("tx_date", dateValue(sms.get("tx_date")));
                item.put("description", str(sms.get("description")));
                item.put("created_at", dateTimeValue(sms.get("created_at")));
                candidates.add(item);
            }

            Map<String, Object> billPayload = new LinkedHashMap<>();
            billPayload.put("bill_id", intValue(bill.get("bill_id")));
            billPayload.put("contract_id", intValue(bill.get("contract_id")));
            billPayload.put("contract_title", str(bill.get("contract_title")));
            billPayload.put("part_b_account", str(bill.get("part_b_account")));
            billPayload.put("amount", billAmount);
            billPayload.put("remark", str(bill.get("remark")));
            billPayload.put("direction", billDirection);
            billPayload.put("due_date", dateValue(bill.get("due_date")));
            billPayload.put("lifecycle_status", str(bill.get("lifecycle_status")));
            billPayload.put("create_datetime", dateTimeValue(bill.get("create_datetime")));

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bill", billPayload);
            row.put("candidate_count", candidates.size());
            row.put("candidates", candidates);
            rows.add(row);
        }

        return page(total == null ? 0 : total, rows, safeLimit, safeOffset);
    }

    @Transactional
    public Map<String, Object> confirm(int messageId, int billId) {
        if (messageId <= 0 || billId <= 0) {
            throw new BizException(400, "message_id和bill_id必须为正整数");
        }

        Map<String, Object> sms;
        try {
            sms = jdbc.queryForMap(
                    "SELECT id, direction, amount FROM sms_records WHERE id = ? LIMIT 1", messageId);
        } catch (Exception e) {
            throw new BizException(400, "短信不存在");
        }

        Map<String, Object> bill;
        try {
            bill = jdbc.queryForMap(
                    "SELECT id, contract_id, amount FROM amount WHERE id = ? AND is_deleted = 0 LIMIT 1", billId);
        } catch (Exception e) {
            throw new BizException(400, "合同款项不存在");
        }

        Integer messageMatched = jdbc.queryForObject("""
                SELECT id FROM message_relation
                WHERE message_id = ? AND COALESCE(status, 1) = 1
                ORDER BY id DESC LIMIT 1
                """, Integer.class, messageId);
        if (messageMatched != null) {
            throw new BizException(409, "该短信已确认匹配，不能重复确认");
        }

        Integer billMatched = jdbc.queryForObject("""
                SELECT id FROM message_relation
                WHERE bill_id = ? AND COALESCE(status, 1) = 1
                ORDER BY id DESC LIMIT 1
                """, Integer.class, billId);
        if (billMatched != null) {
            throw new BizException(409, "该合同款项已被匹配，不能重复确认");
        }

        int relationDirection = "in".equals(str(sms.get("direction"))) ? 0 : 1;
        jdbc.update("""
                INSERT INTO message_relation
                    (contract_id, bill_id, message_id, direction, status, description, modifier,
                     create_datetime, update_datetime)
                VALUES (?, ?, ?, ?, 1, 'manual_ack_confirm', 'contracts_match_ui', NOW(6), NOW(6))
                """, intValue(bill.get("contract_id")), billId, messageId, relationDirection);

        Integer relationId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("relation_id", relationId);
        result.put("message_id", messageId);
        result.put("bill_id", billId);
        result.put("contract_id", intValue(bill.get("contract_id")));
        result.put("sms_amount", round2(num(sms.get("amount"))));
        result.put("bill_amount", round2(num(bill.get("amount"))));
        return result;
    }

    private List<Map<String, Object>> latestAccounts() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.account_tail, s.bank_name, s.balance, s.tx_date, s.id
                FROM sms_records s
                INNER JOIN (
                    SELECT account_tail, MAX(id) AS max_id
                    FROM sms_records
                    WHERE account_tail IS NOT NULL AND account_tail <> ''
                    GROUP BY account_tail
                ) x ON x.max_id = s.id
                """);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("account_tail", str(row.get("account_tail")));
            item.put("bank_name", str(row.get("bank_name")));
            item.put("balance", round2(num(row.get("balance"))));
            item.put("tx_date", dateValue(row.get("tx_date")));
            item.put("id", intValue(row.get("id")));
            result.add(item);
        }
        return result;
    }

    private Map<String, Object> page(int total, List<Map<String, Object>> rows, int limit, int offset) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("rows", rows);
        result.put("limit", limit);
        result.put("offset", offset);
        return result;
    }

    private String guessDirection(String remark, String billType) {
        String type = billType == null ? "" : billType.trim().toLowerCase();
        if ("receivable".equals(type)) return "receivable";
        if ("payable".equals(type)) return "payable";
        if (containsAny(remark, "应收", "回款", "收款", "收入", "结算收入")) return "receivable";
        if (containsAny(remark, "应付", "付款", "支出", "采购", "结算支出")) return "payable";
        return "unknown";
    }

    private String guessPayablePriority(String remark, double pendingAmount) {
        if (containsAny(remark, "税", "工资", "社保", "公积金")) return "P0";
        if (pendingAmount >= 500000) return "P1";
        if (pendingAmount >= 100000) return "P2";
        return "P3";
    }

    private boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) return true;
        }
        return false;
    }

    private int levelOrder(String level) {
        return "high".equals(level) ? 0 : "medium".equals(level) ? 1 : 2;
    }

    private int safeDueDays(Object createDatetime, LocalDate today, int fallbackDays) {
        LocalDateTime created = dateTime(createDatetime);
        LocalDate due = created != null
                ? created.toLocalDate().plusDays(Math.max(1, fallbackDays))
                : today.plusDays(Math.max(1, fallbackDays));
        return (int) ChronoUnit.DAYS.between(today, due);
    }

    private String digits(Object value) {
        return str(value).replaceAll("\\D", "");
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

    private String dateValue(Object value) {
        LocalDate date = parseDate(value);
        return date == null ? null : date.toString();
    }

    private LocalDateTime dateTime(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime dt) return dt;
        if (value instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        String text = String.valueOf(value).trim().replace('T', ' ');
        try { return LocalDateTime.parse(text.substring(0, 19), DATE_TIME); }
        catch (Exception e) {
            LocalDate date = parseDate(text);
            return date == null ? null : date.atStartOfDay();
        }
    }

    private String dateTimeValue(Object value) {
        LocalDateTime dt = dateTime(value);
        return dt == null ? null : dt.format(DATE_TIME);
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
}
