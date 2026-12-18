package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 合同解析结果确认入库，以及已有合同原文的轻量重解析。
 */
@Service
public class ContractImportService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ContractTextParser textParser;

    public ContractImportService(JdbcTemplate jdbc,
                                 ObjectMapper objectMapper,
                                 ContractTextParser textParser) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.textParser = textParser;
    }

    @Transactional
    public Map<String, Object> confirmImport(Map<String, Object> payload) {
        if (payload == null) throw new BizException(400, "请求体不能为空");

        List<NormalizedItem> items = normalizeItems(payload.get("items"));
        if (items.isEmpty()) throw new BizException(400, "没有可入库的有效款项");

        String fileCategory = truncate(str(payload.get("file_category")), 32, "合同");
        String fileName = truncate(str(payload.get("file_name")), 255, "");
        String title = str(payload.get("title")).trim();
        if (title.isEmpty()) {
            String base = fileName;
            int dot = base.lastIndexOf('.');
            if (dot >= 0) base = base.substring(0, dot);
            title = base.isBlank() ? fileCategory + "导入合同" : base;
        }

        Map<String, Object> parsedMeta = new LinkedHashMap<>();
        parsedMeta.put("source", "ocr_import");
        parsedMeta.put("file_category", fileCategory);
        String parsedPayload;
        try {
            parsedPayload = objectMapper.writeValueAsString(parsedMeta);
        } catch (Exception e) {
            parsedPayload = "{\"source\":\"ocr_import\"}";
        }

        String customerName = str(payload.get("customer_name")).trim();
        if (customerName.isEmpty()) customerName = str(payload.get("party_a")).trim();

        jdbc.update("""
                INSERT INTO contract
                    (title, file_path, origin_text, project_name, party_a, party_b, customer_name,
                     part_b_account, category, lifecycle_status, start_date, end_date,
                     parsed_payload, description, modifier, create_datetime, update_datetime)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'active', ?, ?, ?, ?, 'ocr_import_ui', NOW(6), NOW(6))
                """,
                truncate(title, 255, fileCategory + "导入合同"),
                fileName,
                str(payload.get("origin_text")),
                truncate(str(payload.get("project_name")), 255, ""),
                truncate(str(payload.get("party_a")), 255, ""),
                truncate(str(payload.get("party_b")), 255, ""),
                truncate(customerName, 255, ""),
                truncate(str(payload.get("part_b_account")), 64, ""),
                truncate(str(payload.get("category")), 64, "未分类"),
                parseDate(payload.get("start_date")),
                parseDate(payload.get("end_date")),
                parsedPayload,
                "ocr_import:" + fileCategory);

        Integer contractId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
        if (contractId == null || contractId <= 0) {
            throw new BizException(500, "合同创建失败");
        }

        List<Integer> amountIds = new ArrayList<>();
        for (NormalizedItem item : items) {
            jdbc.update("""
                    INSERT INTO amount
                        (contract_id, amount, remark, bill_type, due_date, lifecycle_status,
                         is_finished, description, modifier, create_datetime, update_datetime)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'ocr_import', 'ocr_import_ui', NOW(6), NOW(6))
                    """,
                    contractId,
                    item.amount(),
                    item.remark(),
                    item.billType(),
                    item.dueDate(),
                    item.lifecycle(),
                    "received".equals(item.lifecycle()) ? 1 : 0);
            amountIds.add(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("contract_id", contractId);
        result.put("amount_count", amountIds.size());
        result.put("amount_ids", amountIds);
        return result;
    }

    public Map<String, Object> parseExisting(int contractId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, origin_text FROM contract
                WHERE id = ? AND is_deleted = 0 LIMIT 1
                """, contractId);
        if (rows.isEmpty()) {
            throw new BizException(404, "合同不存在");
        }

        String text = str(rows.get(0).get("origin_text"));
        Map<String, Object> info = textParser.extractContractInfo(text);
        List<Map<String, Object>> candidates = textParser.extractAmountCandidates(text);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> candidate : candidates.stream().limit(200).toList()) {
            double amount = num(candidate.get("amount"));
            if (amount <= 0) continue;
            String sentence = str(candidate.get("sentence"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("amount", round2(amount));
            item.put("remark", sentence.length() > 255 ? sentence.substring(0, 255) : sentence);
            item.put("bill_type", sentence.contains("应收") ? "receivable" : "payable");
            item.put("due_date", candidate.getOrDefault("due_date", ""));
            item.put("lifecycle_status", "pending");
            items.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("contract_id", contractId);
        result.put("contract_info", info);
        result.put("items", items);
        return result;
    }

    private List<NormalizedItem> normalizeItems(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<NormalizedItem> result = new ArrayList<>();
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> map)) continue;
            double amount = round2(num(map.get("amount")));
            if (amount <= 0) continue;

            String lifecycle = normalizeLifecycle(str(map.get("lifecycle_status")),
                    intValue(map.get("is_finished")));
            result.add(new NormalizedItem(
                    amount,
                    truncate(str(map.get("remark")), 255, ""),
                    normalizeBillType(str(map.get("bill_type"))),
                    parseDate(map.get("due_date")),
                    lifecycle));
        }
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

    private record NormalizedItem(double amount,
                                 String remark,
                                 String billType,
                                 LocalDate dueDate,
                                 String lifecycle) {
    }
}
