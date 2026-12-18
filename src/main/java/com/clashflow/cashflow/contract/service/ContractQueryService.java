package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合同、应收应付只读查询与付款优先级规则。
 *
 * <p>迁移自原 Python database.py 中合同看板的核心查询口径；合同写入、OCR、
 * 账单匹配和现金流调度在后续服务中继续迁移。</p>
 */
@Service
public class ContractQueryService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern T_PLUS_DAYS = Pattern.compile("[Tt]\\s*\\+\\s*(\\d{1,3})");
    private static final Pattern CHINESE_DAYS = Pattern.compile("(\\d{1,3})\\s*天");
    private static final Set<String> CLOSED_CONTRACT_STATES = Set.of("ended", "closed", "terminated", "inactive");

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ContractQueryService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> contractDetail(int contractId, boolean includeDeleted) {
        String contractSql = """
                SELECT c.id, c.title, c.file_path, c.origin_text, c.project_name, c.party_a, c.party_b,
                       c.customer_name, c.part_b_account, c.category, c.lifecycle_status,
                       c.start_date, c.end_date, c.is_deleted, c.deleted_at, c.parsed_payload,
                       c.description, c.create_datetime, c.update_datetime
                FROM contract c
                WHERE c.id = ?
                """ + (includeDeleted ? "" : " AND c.is_deleted = 0") + " LIMIT 1";

        List<Map<String, Object>> contracts = jdbc.queryForList(contractSql, contractId);
        if (contracts.isEmpty()) {
            throw new BizException(404, "合同不存在");
        }

        Map<String, Object> contract = new LinkedHashMap<>(contracts.get(0));
        contract.put("id", intValue(contract.get("id")));
        contract.put("start_date", dateValue(contract.get("start_date")));
        contract.put("end_date", dateValue(contract.get("end_date")));
        contract.put("deleted_at", dateTimeValue(contract.get("deleted_at")));
        contract.put("create_datetime", dateTimeValue(contract.get("create_datetime")));
        contract.put("update_datetime", dateTimeValue(contract.get("update_datetime")));
        contract.put("parsed_payload", parseJsonPayload(contract.get("parsed_payload")));

        List<Map<String, Object>> itemRows = jdbc.queryForList("""
                SELECT id, contract_id, amount, remark, bill_type, due_date, lifecycle_status,
                       is_finished, finish_time, is_deleted, deleted_at, description,
                       create_datetime, update_datetime
                FROM amount
                WHERE contract_id = ?
                ORDER BY id DESC
                """, contractId);

        List<Map<String, Object>> items = new ArrayList<>();
        double receivableTotal = 0, payableTotal = 0;
        for (Map<String, Object> raw : itemRows) {
            Map<String, Object> item = new LinkedHashMap<>(raw);
            item.put("id", intValue(item.get("id")));
            item.put("contract_id", intValue(item.get("contract_id")));
            item.put("amount", round2(num(item.get("amount"))));
            item.put("is_deleted", intValue(item.get("is_deleted")));
            item.put("is_finished", intValue(item.get("is_finished")));
            item.put("due_date", dateValue(item.get("due_date")));
            item.put("finish_time", dateTimeValue(item.get("finish_time")));
            item.put("deleted_at", dateTimeValue(item.get("deleted_at")));
            item.put("create_datetime", dateTimeValue(item.get("create_datetime")));
            item.put("update_datetime", dateTimeValue(item.get("update_datetime")));
            items.add(item);

            if (intValue(item.get("is_deleted")) == 0) {
                if ("receivable".equals(str(item.get("bill_type")))) {
                    receivableTotal += num(item.get("amount"));
                } else {
                    payableTotal += num(item.get("amount"));
                }
            }
        }

        String flowType;
        String flowLabel;
        if (receivableTotal > 0 && payableTotal > 0) {
            flowType = "mixed";
            flowLabel = "应收应付合同";
        } else if (receivableTotal > 0) {
            flowType = "receivable";
            flowLabel = "应收合同";
        } else if (payableTotal > 0) {
            flowType = "payable";
            flowLabel = "应付合同";
        } else {
            flowType = "unknown";
            flowLabel = "未判定";
        }
        contract.put("flow_type", flowType);
        contract.put("flow_type_label", flowLabel);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("contract", contract);
        result.put("items", items);
        return result;
    }

    private Object parseJsonPayload(Object value) {
        if (value == null) return null;
        if (value instanceof Map<?, ?> || value instanceof List<?>) return value;
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) return null;
        try {
            return objectMapper.readValue(text, Object.class);
        } catch (Exception e) {
            return Map.of("raw", text);
        }
    }

    public Map<String, Object> overview(String keyword, boolean includeDeleted, int limit, int offset) {
        List<Object> whereParams = new ArrayList<>();
        List<String> conds = new ArrayList<>();
        if (!includeDeleted) conds.add("c.is_deleted = 0");
        if (notBlank(keyword)) {
            String kw = "%" + keyword.trim() + "%";
            conds.add("(c.title LIKE ? OR c.project_name LIKE ? OR c.party_a LIKE ? OR c.party_b LIKE ? "
                    + "OR c.customer_name LIKE ?)");
            for (int i = 0; i < 5; i++) whereParams.add(kw);
        }
        String where = conds.isEmpty() ? " " : " WHERE " + String.join(" AND ", conds) + " ";

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM contract c " + where,
                Long.class, whereParams.toArray());

        List<Object> listParams = new ArrayList<>(whereParams);
        listParams.add(limit);
        listParams.add(offset);
        List<Map<String, Object>> rawRows = jdbc.queryForList("""
                SELECT
                    c.id, c.title, c.project_name, c.party_a, c.party_b, c.customer_name,
                    c.category, c.lifecycle_status, c.start_date, c.end_date,
                    c.is_deleted, c.create_datetime, c.update_datetime,
                    COUNT(a.id) AS item_count,
                    SUM(COALESCE(a.amount, 0)) AS contract_amount_total,
                    SUM(CASE WHEN a.bill_type='receivable' THEN COALESCE(a.amount, 0) ELSE 0 END) AS receivable_total,
                    SUM(CASE WHEN a.bill_type='payable' THEN COALESCE(a.amount, 0) ELSE 0 END) AS payable_total
                FROM contract c
                LEFT JOIN amount a ON a.contract_id = c.id AND a.is_deleted = 0
                """ + where + """
                GROUP BY c.id
                ORDER BY c.id DESC
                LIMIT ? OFFSET ?
                """, listParams.toArray());

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : rawRows) {
            double receivable = num(row.get("receivable_total"));
            double payable = num(row.get("payable_total"));
            Map<String, String> flow = inferFlowType(receivable, payable);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", intValue(row.get("id")));
            item.put("title", str(row.get("title")));
            item.put("project_name", str(row.get("project_name")));
            item.put("party_a", str(row.get("party_a")));
            item.put("party_b", str(row.get("party_b")));
            item.put("customer_name", str(row.get("customer_name")));
            item.put("category", strOrDefault(row.get("category"), "未分类"));
            item.put("lifecycle_status", strOrDefault(row.get("lifecycle_status"), "active"));
            item.put("start_date", dateValue(row.get("start_date")));
            item.put("end_date", dateValue(row.get("end_date")));
            item.put("is_deleted", intValue(row.get("is_deleted")));
            item.put("create_datetime", dateTimeValue(row.get("create_datetime")));
            item.put("update_datetime", dateTimeValue(row.get("update_datetime")));
            item.put("item_count", intValue(row.get("item_count")));
            item.put("contract_amount_total", round2(num(row.get("contract_amount_total"))));
            item.put("receivable_total", round2(receivable));
            item.put("payable_total", round2(payable));
            item.put("flow_type", flow.get("flow_type"));
            item.put("flow_type_label", flow.get("flow_type_label"));
            rows.add(item);
        }

        return Map.of("total", total == null ? 0 : total, "rows", rows);
    }

    public Map<String, Object> receivableDynamic(String keyword, String groupBy, String contractLifecycle,
                                                 String itemLifecycle, String dueStart, String dueEnd,
                                                 boolean includeClosed) {
        String safeGroupBy = Set.of("contract", "customer", "due_date").contains(groupBy) ? groupBy : "contract";
        LocalDate dueStartDate = parseDate(dueStart);
        LocalDate dueEndDate = parseDate(dueEnd);

        List<String> conds = new ArrayList<>(List.of(
                "c.is_deleted = 0", "a.is_deleted = 0", "a.bill_type = 'receivable'"));
        List<Object> params = new ArrayList<>();
        if (notBlank(keyword)) {
            String kw = "%" + keyword.trim() + "%";
            conds.add("(c.title LIKE ? OR c.project_name LIKE ? OR c.party_a LIKE ? OR c.party_b LIKE ? "
                    + "OR c.customer_name LIKE ? OR a.remark LIKE ?)");
            for (int i = 0; i < 6; i++) params.add(kw);
        }
        if (notBlank(contractLifecycle)) {
            conds.add("c.lifecycle_status = ?");
            params.add(contractLifecycle.trim());
        }
        if (dueStartDate != null) {
            conds.add("a.due_date >= ?");
            params.add(dueStartDate);
        }
        if (dueEndDate != null) {
            conds.add("a.due_date <= ?");
            params.add(dueEndDate);
        }

        List<Map<String, Object>> source = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS contract_title, c.project_name,
                       c.party_a, c.party_b, c.customer_name, c.category AS contract_category,
                       c.lifecycle_status AS contract_lifecycle,
                       c.start_date AS contract_start_date, c.end_date AS contract_end_date,
                       a.id AS bill_id, a.amount, a.remark, a.bill_type, a.due_date,
                       a.lifecycle_status AS item_lifecycle, a.is_finished, a.finish_time, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE """ + " " + String.join(" AND ", conds) + " " + """
                ORDER BY COALESCE(a.due_date, '9999-12-31') ASC, a.id DESC
                """, params.toArray());

        LocalDate today = LocalDate.now();
        String filterItemState = normalizeItemLifecycle(itemLifecycle);
        boolean hasItemFilter = notBlank(itemLifecycle);

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, GroupAgg> groups = new LinkedHashMap<>();
        double total = 0, pending = 0, overdue = 0, received = 0, due7d = 0;
        Set<Integer> contractIds = new HashSet<>();
        Set<String> customers = new HashSet<>();

        for (Map<String, Object> row : source) {
            double amount = round2(num(row.get("amount")));
            if (amount <= 0) continue;

            String contractState = normalizeContractLifecycle(str(row.get("contract_lifecycle")));
            if (!includeClosed && CLOSED_CONTRACT_STATES.contains(contractState)) continue;

            LocalDate due = parseDate(row.get("due_date"));
            boolean finished = intValue(row.get("is_finished")) == 1;
            String rawState = normalizeItemLifecycle(str(row.get("item_lifecycle")));
            String finalState;
            if (finished || "received".equals(rawState)) finalState = "received";
            else if (due != null && due.isBefore(today)) finalState = "overdue";
            else finalState = "pending";

            if (hasItemFilter && !filterItemState.equals(finalState)) continue;

            String customer = firstNotBlank(str(row.get("customer_name")), str(row.get("party_a")), "未标注客户");
            DueBucket bucket = receivableBucket(due, today);
            String groupKey;
            String groupLabel;
            int groupOrder;
            if ("customer".equals(safeGroupBy)) {
                groupKey = "customer:" + customer;
                groupLabel = customer;
                groupOrder = 0;
            } else if ("due_date".equals(safeGroupBy)) {
                groupKey = "due:" + bucket.key();
                groupLabel = bucket.label();
                groupOrder = bucket.order();
            } else {
                int contractId = intValue(row.get("contract_id"));
                groupKey = "contract:" + contractId;
                groupLabel = firstNotBlank(str(row.get("contract_title")), "合同-" + contractId);
                groupOrder = 0;
            }

            int overdueDays = due != null && "overdue".equals(finalState)
                    ? Math.abs((int) java.time.temporal.ChronoUnit.DAYS.between(today, due)) : 0;

            Map<String, Object> condition = new LinkedHashMap<>();
            condition.put("contract", str(row.get("contract_title")));
            condition.put("customer", customer);
            condition.put("due_date", dateValue(due));
            condition.put("contract_lifecycle", contractState);
            condition.put("item_lifecycle", finalState);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("contract_id", intValue(row.get("contract_id")));
            item.put("contract_title", str(row.get("contract_title")));
            item.put("project_name", str(row.get("project_name")));
            item.put("customer_name", customer);
            item.put("contract_category", str(row.get("contract_category")));
            item.put("contract_lifecycle", contractState);
            item.put("contract_start_date", dateValue(row.get("contract_start_date")));
            item.put("contract_end_date", dateValue(row.get("contract_end_date")));
            item.put("bill_id", intValue(row.get("bill_id")));
            item.put("amount", amount);
            item.put("remark", str(row.get("remark")));
            item.put("due_date", dateValue(due));
            item.put("due_bucket", bucket.key());
            item.put("due_bucket_label", bucket.label());
            item.put("item_lifecycle", finalState);
            item.put("is_finished", "received".equals(finalState) ? 1 : 0);
            item.put("finish_time", dateTimeValue(row.get("finish_time")));
            item.put("overdue_days", overdueDays);
            item.put("condition_extract", condition);
            item.put("group_key", groupKey);
            item.put("group_label", groupLabel);
            item.put("group_order", groupOrder);
            rows.add(item);

            total += amount;
            if ("received".equals(finalState)) {
                received += amount;
            } else {
                pending += amount;
                if ("overdue".equals(finalState)) overdue += amount;
                if ("pending".equals(finalState) && due != null) {
                    long delta = java.time.temporal.ChronoUnit.DAYS.between(today, due);
                    if (delta >= 0 && delta <= 7) due7d += amount;
                }
            }

            contractIds.add(intValue(row.get("contract_id")));
            customers.add(customer);
            GroupAgg agg = groups.computeIfAbsent(groupKey, k -> new GroupAgg(groupKey, groupLabel, groupOrder));
            agg.itemCount++;
            agg.contractIds.add(intValue(row.get("contract_id")));
            agg.customerIds.add(customer);
            if (due != null) agg.dueDates.add(due.toString());
            agg.total += amount;
            if ("received".equals(finalState)) agg.received += amount;
            else {
                agg.pending += amount;
                if ("overdue".equals(finalState)) agg.overdue += amount;
            }
        }

        List<Map<String, Object>> groupRows = new ArrayList<>();
        for (GroupAgg agg : groups.values()) groupRows.add(agg.toReceivableMap());
        sortGroups(groupRows, "due_date".equals(safeGroupBy));
        rows.sort((a, b) -> {
            int c = Integer.compare(intValue(a.get("group_order")), intValue(b.get("group_order")));
            if (c != 0) return c;
            c = compareDateText(str(a.get("due_date")), str(b.get("due_date")));
            if (c != 0) return c;
            c = Double.compare(num(b.get("amount")), num(a.get("amount")));
            return c != 0 ? c : Integer.compare(intValue(b.get("bill_id")), intValue(a.get("bill_id")));
        });

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("contract_count", contractIds.size());
        summary.put("customer_count", customers.size());
        summary.put("item_count", rows.size());
        summary.put("total_receivable_amount", round2(total));
        summary.put("pending_amount", round2(pending));
        summary.put("overdue_amount", round2(overdue));
        summary.put("received_amount", round2(received));
        summary.put("due_7d_amount", round2(due7d));

        return Map.of(
                "group_by", safeGroupBy,
                "summary", summary,
                "group_options", List.of(
                        Map.of("value", "contract", "label", "按合同"),
                        Map.of("value", "customer", "label", "按客户"),
                        Map.of("value", "due_date", "label", "按到期日")),
                "lifecycle_options", lifecycleOptions(),
                "groups", groupRows,
                "rows", rows);
    }

    public Map<String, Object> receivableAlerts(int remindDays, boolean includeClosed, String keyword) {
        int safeDays = Math.max(1, Math.min(remindDays, 60));
        List<String> conds = new ArrayList<>(List.of(
                "c.is_deleted = 0", "a.is_deleted = 0", "a.bill_type = 'receivable'"));
        List<Object> params = new ArrayList<>();
        if (notBlank(keyword)) {
            String kw = "%" + keyword.trim() + "%";
            conds.add("(c.title LIKE ? OR c.project_name LIKE ? OR c.customer_name LIKE ? OR a.remark LIKE ?)");
            for (int i = 0; i < 4; i++) params.add(kw);
        }

        List<Map<String, Object>> source = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS contract_title, c.project_name, c.party_a,
                       c.customer_name, c.lifecycle_status AS contract_lifecycle,
                       a.id AS bill_id, a.amount, a.remark, a.due_date,
                       a.lifecycle_status AS item_lifecycle, a.is_finished, a.finish_time, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE """ + " " + String.join(" AND ", conds) + " " + """
                ORDER BY COALESCE(a.due_date, '9999-12-31') ASC, a.id DESC
                """, params.toArray());

        LocalDate today = LocalDate.now();
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Integer> levels = new LinkedHashMap<>(Map.of("high", 0, "medium", 0, "low", 0));
        double pendingTotal = 0, overdueTotal = 0, dueSoonTotal = 0;

        for (Map<String, Object> row : source) {
            double amount = round2(num(row.get("amount")));
            if (amount <= 0) continue;
            String contractState = normalizeContractLifecycle(str(row.get("contract_lifecycle")));
            if (!includeClosed && CLOSED_CONTRACT_STATES.contains(contractState)) continue;

            LocalDate due = parseDate(row.get("due_date"));
            if (due == null) {
                LocalDateTime created = dateTime(row.get("create_datetime"));
                due = (created != null ? created.toLocalDate() : today).plusDays(30);
            }
            if (intValue(row.get("is_finished")) == 1
                    || "received".equals(normalizeItemLifecycle(str(row.get("item_lifecycle"))))) continue;

            int delta = (int) java.time.temporal.ChronoUnit.DAYS.between(today, due);
            if (delta > safeDays) continue;

            String state;
            int overdueDays = 0;
            String level;
            String stage;
            if (delta < 0) {
                state = "overdue";
                overdueDays = Math.abs(delta);
                if (overdueDays >= 15) { level = "high"; stage = "升级催收"; }
                else if (overdueDays >= 7) { level = "high"; stage = "重点跟进"; }
                else { level = "medium"; stage = "逾期提醒"; }
            } else {
                state = "pending";
                if (delta <= 1) { level = "high"; stage = "到期临界"; }
                else if (delta <= 3) { level = "medium"; stage = "预警提醒"; }
                else { level = "low"; stage = "常规提醒"; }
            }

            String customer = firstNotBlank(str(row.get("customer_name")), str(row.get("party_a")), "未标注客户");
            levels.computeIfPresent(level, (k, v) -> v + 1);
            pendingTotal += amount;
            if ("overdue".equals(state)) overdueTotal += amount;
            else dueSoonTotal += amount;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("contract_id", intValue(row.get("contract_id")));
            item.put("contract_title", str(row.get("contract_title")));
            item.put("project_name", str(row.get("project_name")));
            item.put("customer_name", customer);
            item.put("bill_id", intValue(row.get("bill_id")));
            item.put("amount", amount);
            item.put("remark", str(row.get("remark")));
            item.put("due_date", due.toString());
            item.put("days_to_due", delta);
            item.put("overdue_days", overdueDays);
            item.put("contract_lifecycle", contractState);
            item.put("item_lifecycle", state);
            item.put("alert_level", level);
            item.put("alert_stage", stage);
            rows.add(item);
        }

        rows.sort((a, b) -> {
            int c = Integer.compare(levelOrder(str(a.get("alert_level"))), levelOrder(str(b.get("alert_level"))));
            if (c != 0) return c;
            c = Integer.compare(intValue(a.get("days_to_due")), intValue(b.get("days_to_due")));
            return c != 0 ? c : Double.compare(num(b.get("amount")), num(a.get("amount")));
        });

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("alert_count", rows.size());
        summary.put("high_count", levels.get("high"));
        summary.put("medium_count", levels.get("medium"));
        summary.put("low_count", levels.get("low"));
        summary.put("pending_total", round2(pendingTotal));
        summary.put("overdue_total", round2(overdueTotal));
        summary.put("due_soon_total", round2(dueSoonTotal));

        return Map.of("remind_days", safeDays, "summary", summary, "rows", rows);
    }

    public Map<String, Object> payableDynamic(String keyword, String groupBy, String contractLifecycle,
                                              String itemLifecycle, String payStart, String payEnd,
                                              boolean includeClosed) {
        String safeGroupBy = Set.of("contract", "supplier", "payment_date").contains(groupBy) ? groupBy : "contract";
        LocalDate payStartDate = parseDate(payStart);
        LocalDate payEndDate = parseDate(payEnd);
        Map<String, Object> rules = getPriorityRules();

        List<String> conds = new ArrayList<>(List.of(
                "c.is_deleted = 0", "a.is_deleted = 0", "a.bill_type = 'payable'"));
        List<Object> params = new ArrayList<>();
        if (notBlank(keyword)) {
            String kw = "%" + keyword.trim() + "%";
            conds.add("(c.title LIKE ? OR c.project_name LIKE ? OR c.party_b LIKE ? OR c.category LIKE ? "
                    + "OR a.remark LIKE ?)");
            for (int i = 0; i < 5; i++) params.add(kw);
        }
        if (notBlank(contractLifecycle)) {
            conds.add("c.lifecycle_status = ?");
            params.add(normalizeContractLifecycle(contractLifecycle));
        }

        List<Map<String, Object>> source = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS contract_title, c.project_name, c.party_a, c.party_b,
                       c.category AS contract_category, c.lifecycle_status AS contract_lifecycle,
                       c.start_date AS contract_start_date, c.end_date AS contract_end_date,
                       a.id AS bill_id, a.amount, a.remark, a.due_date, a.lifecycle_status AS item_lifecycle,
                       a.is_finished, a.finish_time, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE """ + " " + String.join(" AND ", conds) + " ORDER BY a.id DESC", params.toArray());

        LocalDate today = LocalDate.now();
        String filterState = normalizeItemLifecycle(itemLifecycle);
        boolean hasFilter = notBlank(itemLifecycle);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, GroupAgg> groups = new LinkedHashMap<>();
        double total = 0, pending = 0, overdue = 0, paid = 0, due7d = 0;
        int strategicCount = 0;
        Set<Integer> contractIds = new HashSet<>();
        Set<String> suppliers = new HashSet<>();

        for (Map<String, Object> row : source) {
            double amount = round2(num(row.get("amount")));
            if (amount <= 0) continue;
            String contractState = normalizeContractLifecycle(str(row.get("contract_lifecycle")));
            if (!includeClosed && CLOSED_CONTRACT_STATES.contains(contractState)) continue;

            String supplier = firstNotBlank(str(row.get("party_b")), "未标注供应商");
            Map<String, Object> priorityRow = buildPriorityRow(row, supplier, rules, today);
            LocalDate plannedDue = parseDate(priorityRow.get("planned_pay_date"));
            if (payStartDate != null && (plannedDue == null || plannedDue.isBefore(payStartDate))) continue;
            if (payEndDate != null && (plannedDue == null || plannedDue.isAfter(payEndDate))) continue;

            boolean finished = intValue(row.get("is_finished")) == 1;
            String finalState;
            if (finished) finalState = "received";
            else if (intValue(priorityRow.get("days_to_pay")) < 0) finalState = "overdue";
            else finalState = "pending";
            if (hasFilter && !filterState.equals(finalState)) continue;

            int contractId = intValue(row.get("contract_id"));
            String groupKey;
            String groupLabel;
            int groupOrder;
            if ("supplier".equals(safeGroupBy)) {
                groupKey = "supplier:" + supplier;
                groupLabel = supplier;
                groupOrder = 0;
            } else if ("payment_date".equals(safeGroupBy)) {
                int days = intValue(priorityRow.get("days_to_pay"));
                if (days < 0) {
                    groupKey = "pay:overdue";
                    groupLabel = "已逾期待付";
                    groupOrder = 0;
                } else {
                    String dateText = str(priorityRow.get("planned_pay_date"));
                    groupKey = "pay:" + (dateText.isBlank() ? "unspecified" : dateText);
                    groupLabel = dateText.isBlank() ? "未设置付款日" : dateText;
                    groupOrder = 1;
                }
            } else {
                groupKey = "contract:" + contractId;
                groupLabel = firstNotBlank(str(row.get("contract_title")), "合同-" + contractId);
                groupOrder = 0;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("contract_id", contractId);
            item.put("contract_title", str(row.get("contract_title")));
            item.put("project_name", str(row.get("project_name")));
            item.put("supplier_name", supplier);
            item.put("contract_category", str(row.get("contract_category")));
            item.put("contract_lifecycle", contractState);
            item.put("bill_id", intValue(row.get("bill_id")));
            item.put("amount", amount);
            item.put("remark", str(row.get("remark")));
            item.put("pay_date", priorityRow.get("planned_pay_date"));
            item.put("days_to_pay", priorityRow.get("days_to_pay"));
            item.put("overdue_days", priorityRow.get("overdue_days"));
            item.put("item_lifecycle", finalState);
            item.put("priority", priorityRow.get("priority"));
            item.put("priority_score", priorityRow.get("priority_score"));
            item.put("priority_reason", priorityRow.get("priority_reason"));
            item.put("strategic_supplier", priorityRow.get("strategic_supplier"));
            item.put("group_key", groupKey);
            item.put("group_label", groupLabel);
            item.put("group_order", groupOrder);
            rows.add(item);

            total += amount;
            if ("received".equals(finalState)) paid += amount;
            else {
                pending += amount;
                if ("overdue".equals(finalState)) overdue += amount;
                int days = intValue(item.get("days_to_pay"));
                if ("pending".equals(finalState) && days >= 0 && days <= 7) due7d += amount;
            }
            if (Boolean.TRUE.equals(priorityRow.get("strategic_supplier"))) strategicCount++;
            contractIds.add(contractId);
            suppliers.add(supplier);

            GroupAgg agg = groups.computeIfAbsent(groupKey, k -> new GroupAgg(groupKey, groupLabel, groupOrder));
            agg.itemCount++;
            agg.contractIds.add(contractId);
            agg.supplierIds.add(supplier);
            agg.total += amount;
            if ("received".equals(finalState)) agg.paid += amount;
            else {
                agg.pending += amount;
                if ("overdue".equals(finalState)) agg.overdue += amount;
            }
        }

        List<Map<String, Object>> groupRows = new ArrayList<>();
        for (GroupAgg agg : groups.values()) groupRows.add(agg.toPayableMap());
        sortGroups(groupRows, "payment_date".equals(safeGroupBy));
        rows.sort((a, b) -> {
            int c = Integer.compare(intValue(a.get("group_order")), intValue(b.get("group_order")));
            if (c != 0) return c;
            c = Integer.compare(intValue(a.get("days_to_pay")), intValue(b.get("days_to_pay")));
            if (c != 0) return c;
            c = Integer.compare(priorityOrder(str(a.get("priority"))), priorityOrder(str(b.get("priority"))));
            return c != 0 ? c : Double.compare(num(b.get("amount")), num(a.get("amount")));
        });

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("contract_count", contractIds.size());
        summary.put("supplier_count", suppliers.size());
        summary.put("item_count", rows.size());
        summary.put("total_payable_amount", round2(total));
        summary.put("pending_amount", round2(pending));
        summary.put("overdue_amount", round2(overdue));
        summary.put("paid_amount", round2(paid));
        summary.put("due_7d_amount", round2(due7d));
        summary.put("strategic_item_count", strategicCount);

        return Map.of(
                "group_by", safeGroupBy,
                "summary", summary,
                "group_options", List.of(
                        Map.of("value", "contract", "label", "按合同"),
                        Map.of("value", "supplier", "label", "按供应商"),
                        Map.of("value", "payment_date", "label", "按付款日")),
                "lifecycle_options", lifecycleOptions(),
                "groups", groupRows,
                "rows", rows);
    }

    public Map<String, Object> getPriorityRules() {
        String raw = jdbc.query("SELECT state_value FROM sync_state WHERE state_key='payable_priority_rules_v1' LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null);
        Map<String, Object> safe = normalizeRules(parseJsonMap(raw));
        if (!notBlank(raw)) persistRules(safe);
        return safe;
    }

    public Map<String, Object> savePriorityRules(Map<String, Object> payload) {
        Map<String, Object> merged = new LinkedHashMap<>(loadPriorityRules());
        if (payload != null) merged.putAll(payload);
        Map<String, Object> safe = normalizeRules(merged);
        persistRules(safe);
        return safe;
    }

    private Map<String, Object> loadPriorityRules() {
        String raw = jdbc.query("SELECT state_value FROM sync_state WHERE state_key='payable_priority_rules_v1' LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null);
        return normalizeRules(parseJsonMap(raw));
    }

    private void persistRules(Map<String, Object> safe) {
        try {
            String json = objectMapper.writeValueAsString(safe);
            jdbc.update("""
                    INSERT INTO sync_state(state_key, state_value) VALUES ('payable_priority_rules_v1', ?)
                    ON DUPLICATE KEY UPDATE state_value=VALUES(state_value), update_datetime=NOW(6)
                    """, json);
        } catch (Exception e) {
            throw new IllegalStateException("付款优先级规则序列化失败", e);
        }
    }

    public double latestTotalBalance() {
        Double value = jdbc.queryForObject("""
                SELECT SUM(s.balance)
                FROM sms_records s
                INNER JOIN (
                    SELECT account_tail, MAX(id) AS max_id
                    FROM sms_records
                    WHERE account_tail IS NOT NULL AND account_tail <> ''
                    GROUP BY account_tail
                ) m ON m.max_id = s.id
                """, Double.class);
        return round2(value == null ? 0 : value);
    }

    public LocalDate resolvePayableDueDate(Map<String, Object> row) {
        return inferPayableDueDate(parseDate(row.get("due_date")), str(row.get("remark")),
                parseDate(row.get("contract_start_date")), dateTime(row.get("create_datetime")), LocalDate.now());
    }

    public Map<String, Object> prioritySuggestions(double availableFunds, int horizonDays) {
        Map<String, Object> rules = getPriorityRules();
        int safeHorizon = clampInt(horizonDays > 0 ? horizonDays : intValue(rules.get("horizon_days"), 30), 1, 120);
        List<Map<String, Object>> source = jdbc.queryForList("""
                SELECT c.id AS contract_id, c.title AS contract_title, c.project_name, c.party_b,
                       c.category AS contract_category, c.start_date AS contract_start_date,
                       a.id AS bill_id, a.amount, a.remark, a.due_date, a.lifecycle_status AS item_lifecycle,
                       a.is_finished, a.create_datetime
                FROM amount a
                INNER JOIN contract c ON c.id = a.contract_id
                WHERE a.is_deleted = 0 AND c.is_deleted = 0 AND a.bill_type = 'payable'
                ORDER BY a.id DESC
                """);

        LocalDate today = LocalDate.now();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : source) {
            if (intValue(row.get("is_finished")) == 1) continue;
            String supplier = firstNotBlank(str(row.get("party_b")), "未标注供应商");
            Map<String, Object> detail = buildPriorityRow(row, supplier, rules, today);
            if (intValue(detail.get("days_to_pay")) > safeHorizon) continue;
            rows.add(detail);
        }

        rows.sort((a, b) -> {
            int c = Integer.compare(priorityOrder(str(a.get("priority"))), priorityOrder(str(b.get("priority"))));
            if (c != 0) return c;
            c = Integer.compare(intValue(a.get("days_to_pay")), intValue(b.get("days_to_pay")));
            if (c != 0) return c;
            c = Integer.compare(intValue(b.get("priority_score")), intValue(a.get("priority_score")));
            return c != 0 ? c : Double.compare(num(b.get("amount")), num(a.get("amount")));
        });

        double funds = availableFunds > 0 ? round2(availableFunds) : latestTotalBalance();
        double left = funds;
        double payableTotal = 0, allocatedTotal = 0;
        int order = 1;
        for (Map<String, Object> row : rows) {
            double amount = round2(num(row.get("amount")));
            double alloc = round2(Math.min(Math.max(left, 0), amount));
            left = round2(Math.max(left - alloc, 0));
            payableTotal += amount;
            allocatedTotal += alloc;
            row.put("order_no", order++);
            row.put("recommended_pay_amount", alloc);
            row.put("uncovered_amount", round2(Math.max(amount - alloc, 0)));
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("horizon_days", safeHorizon);
        summary.put("item_count", rows.size());
        summary.put("available_funds", funds);
        summary.put("payable_total", round2(payableTotal));
        summary.put("allocated_total", round2(allocatedTotal));
        summary.put("shortage_total", round2(Math.max(payableTotal - allocatedTotal, 0)));
        return Map.of("rules", rules, "summary", summary, "rows", rows);
    }

    private Map<String, Object> buildPriorityRow(Map<String, Object> row, String supplier,
                                                  Map<String, Object> rules, LocalDate today) {
        double amount = round2(num(row.get("amount")));
        LocalDate due = inferPayableDueDate(parseDate(row.get("due_date")), str(row.get("remark")),
                parseDate(row.get("contract_start_date")), dateTime(row.get("create_datetime")), today);
        int days = (int) java.time.temporal.ChronoUnit.DAYS.between(today, due);
        int overdueDays = days < 0 ? Math.abs(days) : 0;
        String category = str(row.get("contract_category"));
        String remark = str(row.get("remark"));

        Set<String> strategicSuppliers = new HashSet<>(stringList(rules.get("strategic_suppliers")));
        List<String> strategicKeywords = stringList(rules.get("strategic_keywords"));
        List<String> hardKeywords = stringList(rules.get("hard_protect_keywords"));
        boolean strategic = strategicSuppliers.contains(supplier);
        if (!strategic) {
            String mix = supplier + " " + category + " " + remark;
            strategic = strategicKeywords.stream().anyMatch(mix::contains);
        }
        boolean hardProtect = hardKeywords.stream().anyMatch(remark::contains);

        int score = 0;
        List<String> reasons = new ArrayList<>();
        if (days < 0) {
            score += intValue(rules.get("overdue_weight"));
            reasons.add("已逾期" + overdueDays + "天");
        } else if (days <= 3) {
            score += intValue(rules.get("due_soon_weight"));
            reasons.add("3天内到期");
        } else if (days <= 7) {
            score += Math.max(10, (int) (intValue(rules.get("due_soon_weight")) * 0.7));
            reasons.add("7天内到期");
        }

        if (amount >= 1_000_000) {
            score += intValue(rules.get("large_amount_weight"));
            reasons.add("高金额");
        } else if (amount >= 300_000) {
            score += Math.max(10, (int) (intValue(rules.get("large_amount_weight")) * 0.7));
            reasons.add("中高金额");
        }
        if (strategic) {
            score += intValue(rules.get("strategic_weight"));
            reasons.add("战略供应商");
        }
        if (hardProtect) {
            score += intValue(rules.get("hard_protect_weight"));
            reasons.add("刚性支出");
        }

        String priority = score >= 180 ? "P0" : score >= 120 ? "P1" : score >= 70 ? "P2" : "P3";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("contract_id", intValue(row.get("contract_id")));
        result.put("contract_title", str(row.get("contract_title")));
        result.put("supplier_name", supplier);
        result.put("contract_category", category);
        result.put("bill_id", intValue(row.get("bill_id")));
        result.put("amount", amount);
        result.put("remark", remark);
        result.put("planned_pay_date", due.toString());
        result.put("days_to_pay", days);
        result.put("overdue_days", overdueDays);
        result.put("strategic_supplier", strategic);
        result.put("hard_protect", hardProtect);
        result.put("priority", priority);
        result.put("priority_score", score);
        result.put("priority_reason", reasons.isEmpty() ? "常规规则" : String.join("、", reasons));
        return result;
    }

    private LocalDate inferPayableDueDate(LocalDate due, String remark, LocalDate contractStart,
                                          LocalDateTime created, LocalDate today) {
        if (due != null) return due;
        LocalDate base = contractStart;
        if (base == null && created != null) base = created.toLocalDate();
        if (base == null) base = today;
        Integer days = parsePaymentDays(remark);
        return base.plusDays(days == null ? 30 : days);
    }

    private Integer parsePaymentDays(String remark) {
        if (!notBlank(remark)) return null;
        Matcher t = T_PLUS_DAYS.matcher(remark);
        if (t.find()) return clampInt(Integer.parseInt(t.group(1)), 1, 365);
        Matcher cn = CHINESE_DAYS.matcher(remark);
        if (cn.find()) return clampInt(Integer.parseInt(cn.group(1)), 1, 365);
        return null;
    }

    private Map<String, Object> normalizeRules(Map<String, Object> src) {
        Map<String, Object> safe = new LinkedHashMap<>();
        safe.put("remind_days", clampInt(intValue(src.get("remind_days"), 7), 1, 60));
        safe.put("horizon_days", clampInt(intValue(src.get("horizon_days"), 30), 1, 120));
        safe.put("minimum_reserve_ratio",
                BigDecimal.valueOf(clampDouble(num(src.get("minimum_reserve_ratio"), 0.30), 0, 0.95))
                        .setScale(4, RoundingMode.HALF_UP).doubleValue());
        safe.put("strategic_suppliers", stringList(src.get("strategic_suppliers")));
        safe.put("strategic_keywords", stringListOrDefault(src.get("strategic_keywords"),
                List.of("战略", "核心", "一级供应商")));
        safe.put("hard_protect_keywords", stringListOrDefault(src.get("hard_protect_keywords"),
                List.of("税", "工资", "社保", "公积金")));
        safe.put("overdue_weight", clampInt(intValue(src.get("overdue_weight"), 100), 0, 300));
        safe.put("due_soon_weight", clampInt(intValue(src.get("due_soon_weight"), 70), 0, 300));
        safe.put("strategic_weight", clampInt(intValue(src.get("strategic_weight"), 70), 0, 300));
        safe.put("hard_protect_weight", clampInt(intValue(src.get("hard_protect_weight"), 80), 0, 300));
        safe.put("large_amount_weight", clampInt(intValue(src.get("large_amount_weight"), 40), 0, 300));
        return safe;
    }

    private Map<String, Object> parseJsonMap(String raw) {
        if (!notBlank(raw)) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(raw, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private Map<String, Object> lifecycleOptions() {
        return Map.of(
                "contract", List.of("active", "paused", "ended"),
                "item", List.of("pending", "overdue", "received"));
    }

    private void sortGroups(List<Map<String, Object>> groups, boolean dateMode) {
        groups.sort((a, b) -> {
            if (dateMode) {
                int c = Integer.compare(intValue(a.get("group_order")), intValue(b.get("group_order")));
                return c != 0 ? c : str(a.get("group_label")).compareTo(str(b.get("group_label")));
            }
            int c = Double.compare(num(b.get("pending_amount")), num(a.get("pending_amount")));
            if (c != 0) return c;
            c = Double.compare(num(b.get("total_amount")), num(a.get("total_amount")));
            return c != 0 ? c : str(a.get("group_label")).compareTo(str(b.get("group_label")));
        });
    }

    private Map<String, String> inferFlowType(double receivable, double payable) {
        boolean recv = receivable > 0;
        boolean pay = payable > 0;
        if (recv && pay) return Map.of("flow_type", "mixed", "flow_type_label", "应收应付合同");
        if (recv) return Map.of("flow_type", "receivable", "flow_type_label", "应收合同");
        if (pay) return Map.of("flow_type", "payable", "flow_type_label", "应付合同");
        return Map.of("flow_type", "unknown", "flow_type_label", "未判定");
    }

    private DueBucket receivableBucket(LocalDate due, LocalDate today) {
        if (due == null) return new DueBucket("no_due", "未设置到期日", 6);
        long delta = java.time.temporal.ChronoUnit.DAYS.between(today, due);
        if (delta < 0) return new DueBucket("overdue", "已逾期", 0);
        if (delta == 0) return new DueBucket("today", "今日到期", 1);
        if (delta <= 7) return new DueBucket("within_7d", "7天内到期", 2);
        if (delta <= 30) return new DueBucket("within_30d", "30天内到期", 3);
        if (delta <= 90) return new DueBucket("within_90d", "90天内到期", 4);
        return new DueBucket("later", "90天后到期", 5);
    }

    private String normalizeItemLifecycle(String value) {
        String raw = str(value).toLowerCase();
        if (Set.of("received", "done", "finished", "已完成", "已回款").contains(raw)) return "received";
        if (Set.of("overdue", "逾期").contains(raw)) return "overdue";
        return "pending";
    }

    private String normalizeContractLifecycle(String value) {
        String raw = str(value).toLowerCase();
        if (Set.of("ended", "closed", "terminated", "inactive", "已结束").contains(raw)) return "ended";
        if (Set.of("paused", "suspended", "暂停").contains(raw)) return "paused";
        return "active";
    }

    private int levelOrder(String level) {
        return "high".equals(level) ? 0 : "medium".equals(level) ? 1 : 2;
    }

    private int priorityOrder(String priority) {
        return "P0".equals(priority) ? 0 : "P1".equals(priority) ? 1 : "P2".equals(priority) ? 2 : 3;
    }

    private int compareDateText(String a, String b) {
        String left = a.isBlank() ? "9999-12-31" : a;
        String right = b.isBlank() ? "9999-12-31" : b;
        return left.compareTo(right);
    }

    private List<String> stringList(Object value) {
        if (value instanceof Iterable<?> iterable) {
            List<String> result = new ArrayList<>();
            for (Object o : iterable) {
                String text = str(o).trim();
                if (!text.isBlank()) result.add(text);
            }
            return result.stream().limit(200).toList();
        }
        if (value instanceof String text && notBlank(text)) {
            return java.util.Arrays.stream(text.split("[，,;；\\n]+"))
                    .map(String::trim).filter(s -> !s.isEmpty()).limit(200).toList();
        }
        return List.of();
    }

    private List<String> stringListOrDefault(Object value, List<String> fallback) {
        List<String> result = stringList(value);
        return result.isEmpty() && (value == null || (value instanceof String s && s.isBlank())) ? fallback : result;
    }

    private LocalDate parseDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d;
        if (value instanceof java.sql.Date d) return d.toLocalDate();
        if (value instanceof LocalDateTime dt) return dt.toLocalDate();
        String text = str(value).trim();
        if (text.length() < 10) return null;
        try {
            return LocalDate.parse(text.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDateTime dateTime(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime dt) return dt;
        if (value instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (value instanceof java.util.Date d) return new java.sql.Timestamp(d.getTime()).toLocalDateTime();
        String text = str(value).trim().replace('T', ' ');
        if (text.length() >= 19) {
            try { return LocalDateTime.parse(text.substring(0, 19), DATE_TIME); }
            catch (Exception ignored) { }
        }
        LocalDate date = parseDate(text);
        return date == null ? null : date.atStartOfDay();
    }

    private String dateValue(Object value) {
        LocalDate date = parseDate(value);
        return date == null ? null : date.toString();
    }

    private String dateTimeValue(Object value) {
        LocalDateTime dt = dateTime(value);
        return dt == null ? null : dt.format(DATE_TIME);
    }

    private String firstNotBlank(String... values) {
        for (String value : values) if (notBlank(value)) return value.trim();
        return "";
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String strOrDefault(Object value, String fallback) {
        String text = str(value);
        return text.isBlank() ? fallback : text;
    }

    private double num(Object value) {
        if (value == null) return 0;
        if (value instanceof Boolean b) return b ? 1 : 0;
        if (value instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(value)); }
        catch (Exception e) { return 0; }
    }

    private double num(Object value, double fallback) {
        return value == null ? fallback : num(value);
    }

    private int intValue(Object value) {
        return (int) Math.round(num(value));
    }

    private int intValue(Object value, int fallback) {
        return value == null ? fallback : intValue(value);
    }

    private int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private record DueBucket(String key, String label, int order) {
    }

    private static final class GroupAgg {
        private final String key;
        private final String label;
        private final int order;
        private int itemCount;
        private final Set<Integer> contractIds = new HashSet<>();
        private final Set<String> customerIds = new HashSet<>();
        private final Set<String> supplierIds = new HashSet<>();
        private final List<String> dueDates = new ArrayList<>();
        private double total;
        private double pending;
        private double overdue;
        private double received;
        private double paid;

        private GroupAgg(String key, String label, int order) {
            this.key = key;
            this.label = label;
            this.order = order;
        }

        private Map<String, Object> baseMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("group_key", key);
            map.put("group_label", label);
            map.put("group_order", order);
            map.put("item_count", itemCount);
            map.put("contract_count", contractIds.size());
            return map;
        }

        private Map<String, Object> toReceivableMap() {
            Map<String, Object> map = baseMap();
            map.put("customer_count", customerIds.size());
            map.put("total_amount", round(total));
            map.put("pending_amount", round(pending));
            map.put("overdue_amount", round(overdue));
            map.put("received_amount", round(received));
            dueDates.sort(String::compareTo);
            map.put("earliest_due_date", dueDates.isEmpty() ? null : dueDates.get(0));
            map.put("latest_due_date", dueDates.isEmpty() ? null : dueDates.get(dueDates.size() - 1));
            return map;
        }

        private Map<String, Object> toPayableMap() {
            Map<String, Object> map = baseMap();
            map.put("supplier_count", supplierIds.size());
            map.put("total_amount", round(total));
            map.put("pending_amount", round(pending));
            map.put("overdue_amount", round(overdue));
            map.put("paid_amount", round(paid));
            return map;
        }

        private static double round(double value) {
            return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
        }
    }
}
