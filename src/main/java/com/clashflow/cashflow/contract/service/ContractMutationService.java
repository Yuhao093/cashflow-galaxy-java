package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 合同分类、编辑、软删除和生命周期同步。
 * 迁移自 Python database.py 中合同管理写入函数。
 */
@Service
public class ContractMutationService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

    public ContractMutationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> classify(int contractId, Map<String, Object> payload) {
        int affected = jdbc.update("""
                UPDATE contract
                SET category = ?, lifecycle_status = ?, start_date = ?, end_date = ?,
                    modifier = 'contracts_classify_api', update_datetime = NOW(6)
                WHERE id = ? AND is_deleted = 0
                """,
                truncate(str(payload.get("category")), 64, "未分类"),
                truncate(str(payload.get("lifecycle_status")), 32, "active"),
                parseDate(payload.get("start_date")),
                parseDate(payload.get("end_date")),
                contractId);

        if (affected <= 0) throw new BizException(404, "合同不存在或已删除");
        return Map.of("updated", affected);
    }

    @Transactional
    public Map<String, Object> update(int contractId, Map<String, Object> payload) {
        String customerName = str(payload.get("customer_name")).trim();
        if (customerName.isEmpty()) customerName = str(payload.get("party_a")).trim();

        int affected = jdbc.update("""
                UPDATE contract
                SET title = ?, project_name = ?, party_a = ?, party_b = ?, customer_name = ?,
                    part_b_account = ?, category = ?, lifecycle_status = ?, start_date = ?, end_date = ?,
                    description = ?, modifier = 'contracts_update_api', update_datetime = NOW(6)
                WHERE id = ? AND is_deleted = 0
                """,
                truncate(str(payload.get("title")), 255, ""),
                truncate(str(payload.get("project_name")), 255, ""),
                truncate(str(payload.get("party_a")), 255, ""),
                truncate(str(payload.get("party_b")), 255, ""),
                truncate(customerName, 255, ""),
                truncate(str(payload.get("part_b_account")), 64, ""),
                truncate(str(payload.get("category")), 64, "未分类"),
                truncate(str(payload.get("lifecycle_status")), 32, "active"),
                parseDate(payload.get("start_date")),
                parseDate(payload.get("end_date")),
                truncate(str(payload.get("description")), 255, ""),
                contractId);

        if (affected <= 0) {
            throw new BizException(404, "合同不存在或已删除");
        }

        jdbc.update("""
                UPDATE amount
                SET is_deleted = 1, deleted_at = NOW(6), update_datetime = NOW(6)
                WHERE contract_id = ?
                """, contractId);

        Object itemsValue = payload.get("items");
        List<?> rawItems = itemsValue instanceof List<?> list ? list : List.of();
        int inserted = 0;
        for (Object value : rawItems) {
            if (!(value instanceof Map<?, ?> raw)) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            raw.forEach((k, v) -> item.put(String.valueOf(k), v));

            double amount = round2(num(item.get("amount")));
            if (amount <= 0) continue;

            int finished = intValue(item.get("is_finished"));
            String lifecycle = normalizeLifecycle(str(item.get("lifecycle_status")), finished);
            jdbc.update("""
                    INSERT INTO amount
                        (contract_id, amount, remark, bill_type, due_date, lifecycle_status,
                         is_finished, description, modifier, create_datetime, update_datetime)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'manual_edit', 'contracts_update_api', NOW(6), NOW(6))
                    """,
                    contractId,
                    amount,
                    truncate(str(item.get("remark")), 255, ""),
                    normalizeBillType(str(item.get("bill_type"))),
                    parseDate(item.get("due_date")),
                    lifecycle,
                    finished == 1 || "received".equals(lifecycle) ? 1 : 0);
            inserted++;
        }

        return Map.of("updated", 1, "item_count", inserted);
    }

    @Transactional
    public Map<String, Object> softDelete(int contractId) {
        int deleted = jdbc.update("""
                UPDATE contract
                SET is_deleted = 1, deleted_at = NOW(6), modifier = 'contracts_delete_api',
                    update_datetime = NOW(6)
                WHERE id = ? AND is_deleted = 0
                """, contractId);
        if (deleted > 0) {
            jdbc.update("""
                    UPDATE amount
                    SET is_deleted = 1, deleted_at = NOW(6), update_datetime = NOW(6)
                    WHERE contract_id = ? AND is_deleted = 0
                    """, contractId);
        }
        return Map.of("deleted", deleted);
    }

    @Transactional
    public Map<String, Object> syncLifecycle() {
        String lastSyncAt = "1970-01-01 00:00:00";
        List<String> states = jdbc.queryForList(
                "SELECT state_value FROM sync_state WHERE state_key = 'contracts_last_sync_at' LIMIT 1",
                String.class);
        if (!states.isEmpty() && !states.get(0).isBlank()) lastSyncAt = states.get(0);

        int deletedCount = jdbc.update("""
                UPDATE contract
                SET is_deleted = 1, deleted_at = NOW(6), modifier = 'contracts_sync_api',
                    update_datetime = NOW(6)
                WHERE is_deleted = 0
                  AND (lifecycle_status = 'ended' OR (end_date IS NOT NULL AND end_date < CURDATE()))
                """);

        List<Map<String, Object>> newRows = jdbc.queryForList("""
                SELECT id, title, create_datetime
                FROM contract
                WHERE is_deleted = 0 AND create_datetime > ?
                ORDER BY create_datetime DESC
                LIMIT 30
                """, lastSyncAt);

        String now = LocalDateTime.now().format(DATE_TIME);
        jdbc.update("""
                INSERT INTO sync_state (state_key, state_value, create_datetime, update_datetime)
                VALUES ('contracts_last_sync_at', ?, NOW(6), NOW(6))
                ON DUPLICATE KEY UPDATE state_value = VALUES(state_value), update_datetime = NOW(6)
                """, now);

        List<Map<String, Object>> contracts = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        for (Map<String, Object> row : newRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", intValue(row.get("id")));
            item.put("title", str(row.get("title")));
            Object created = row.get("create_datetime");
            item.put("create_datetime", created instanceof LocalDateTime dt ? dt.format(DATE_TIME) : str(created));
            contracts.add(item);
            notices.add("新合同：" + item.get("title"));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted_count", deletedCount);
        result.put("new_contract_count", contracts.size());
        result.put("new_contracts", contracts);
        result.put("notice", notices.isEmpty() ? "暂无新增合同" : String.join("；", notices));
        return result;
    }

    private String normalizeBillType(String value) {
        String raw = value == null ? "" : value.trim().toLowerCase();
        if (Set.of("receivable", "in", "应收").contains(raw)) return "receivable";
        return "payable";
    }

    private String normalizeLifecycle(String value, int finished) {
        String raw = value == null ? "" : value.trim().toLowerCase();
        if (finished == 1 || Set.of("received", "done", "finished", "已完成", "已回款").contains(raw)) {
            return "received";
        }
        if (Set.of("overdue", "逾期").contains(raw)) return "overdue";
        return "pending";
    }

    private LocalDate parseDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d;
        if (value instanceof java.sql.Date d) return d.toLocalDate();
        if (value instanceof LocalDateTime dt) return dt.toLocalDate();
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "null".equalsIgnoreCase(text)) return null;
        try {
            return LocalDate.parse(text.substring(0, 10));
        } catch (Exception e) {
            throw new BizException(400, "日期格式应为YYYY-MM-DD：" + text);
        }
    }

    private String truncate(String value, int max, String fallback) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) text = fallback;
        return text.length() > max ? text.substring(0, max) : text;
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

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
