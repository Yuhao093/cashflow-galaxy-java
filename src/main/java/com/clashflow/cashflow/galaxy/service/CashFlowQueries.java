package com.clashflow.cashflow.galaxy.service;

import com.clashflow.cashflow.cache.CacheService;
import com.clashflow.cashflow.common.DateTimes;
import com.clashflow.cashflow.galaxy.model.AccountMetric;
import com.clashflow.cashflow.sms.mapper.SmsRecordMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 现金流只读查询：账户指标、汇总、趋势、银行分布与流水明细。
 * 汇总结果按条件写入 Redis 缓存；Redis 不可用时 CacheService 自动降级查库。
 */
@Service
public class CashFlowQueries {

    public static final String CACHE_PREFIX = "cashflow:v1:";
    private static final String SUMS =
            "COALESCE(SUM(CASE WHEN direction = 'in' THEN amount ELSE 0 END), 0) AS inflow, "
                    + "COALESCE(SUM(CASE WHEN direction = 'out' THEN amount ELSE 0 END), 0) AS outflow";

    private final NamedParameterJdbcTemplate jdbc;
    private final SmsRecordMapper recordMapper;
    private final JsonNode organization;
    private final CacheService cache;

    public CashFlowQueries(NamedParameterJdbcTemplate jdbc, SmsRecordMapper recordMapper, ObjectMapper json,
                           CacheService cache,
                           @Value("${cashflow.organization:classpath:data/company_structure.json}") Resource org)
            throws IOException {
        this.jdbc = jdbc;
        this.recordMapper = recordMapper;
        this.cache = cache;
        try (var input = org.getInputStream()) {
            this.organization = json.readTree(input);
        }
    }

    public JsonNode companies() {
        return organization.deepCopy();
    }

    /**
     * 账户指标 = 所选日期区间的收支合计 + 截至 date_to 的最后一条余额（窗口函数取每账户最新一笔）。
     */
    public List<AccountMetric> accountMetrics(LocalDate from, LocalDate to) {
        checkRange(from, to);
        MapSqlParameterSource args = new MapSqlParameterSource();
        StringBuilder flow = new StringBuilder("SELECT bank_name, account_tail, " + SUMS
                + ", COUNT(*) AS tx_count FROM sms_records WHERE 1 = 1");
        appendRange(flow, args, from, to);
        flow.append(" GROUP BY bank_name, account_tail");

        MapSqlParameterSource balanceArgs = new MapSqlParameterSource();
        StringBuilder latest = new StringBuilder(
                "SELECT bank_name, account_tail, balance FROM (SELECT bank_name, account_tail, balance, "
                        + "ROW_NUMBER() OVER (PARTITION BY bank_name, account_tail ORDER BY tx_date DESC, id DESC) rn "
                        + "FROM sms_records WHERE 1 = 1");
        appendRange(latest, balanceArgs, null, to);
        latest.append(") t WHERE rn = 1");

        String sql = "SELECT b.bank_name, b.account_tail, b.balance, COALESCE(f.inflow, 0) AS inflow, "
                + "COALESCE(f.outflow, 0) AS outflow, COALESCE(f.tx_count, 0) AS tx_count, "
                + "COALESCE((SELECT MAX(a.company_short) FROM accounts a "
                + "WHERE a.tail = b.account_tail AND a.bank_name = b.bank_name), '未映射公司') AS company_short "
                + "FROM (" + latest + ") b LEFT JOIN (" + flow + ") f "
                + "ON b.bank_name = f.bank_name AND b.account_tail = f.account_tail";
        MapSqlParameterSource merged = new MapSqlParameterSource();
        args.getValues().forEach(merged::addValue);
        balanceArgs.getValues().forEach(merged::addValue);
        return jdbc.query(sql, merged, (rs, n) -> {
            AccountMetric m = new AccountMetric();
            m.setTail(rs.getString("account_tail"));
            m.setBankName(rs.getString("bank_name"));
            m.setCompanyShort(rs.getString("company_short"));
            m.setInflow(scale(toDecimal(rs.getObject("inflow"))));
            m.setOutflow(scale(toDecimal(rs.getObject("outflow"))));
            m.setBalance(scale(toDecimal(rs.getObject("balance"))));
            m.setTxCount(rs.getInt("tx_count"));
            return m;
        });
    }

    public Map<String, Object> records(Map<String, String> q, int defaultLimit, boolean allowScope) {
        Filter f = filter(q, allowScope);
        int limit = Math.max(1, Math.min(200, Integer.parseInt(q.getOrDefault("limit", String.valueOf(defaultLimit)))));
        int offset = Math.max(0, Integer.parseInt(q.getOrDefault("offset", "0")));
        var rows = recordMapper.selectTxnRows(f.bank, f.tail, f.direction, f.source, f.from, f.to, f.tails, limit, offset);
        long total = recordMapper.countTxnRows(f.bank, f.tail, f.direction, f.source, f.from, f.to, f.tails);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", 0);
        result.put("data", rows);
        result.put("total", total);
        result.put("count", rows.size());
        return result;
    }

    public record Summary(BigDecimal inflow, BigDecimal outflow, BigDecimal balance, int accountCount) {
    }

    public Summary summary(Map<String, String> q) {
        Filter f = filter(q, true);
        String cacheKey = CACHE_PREFIX + "summary:"
                + UUID.nameUUIDFromBytes(f.cacheKey().getBytes(StandardCharsets.UTF_8));
        var cached = cache.get(cacheKey, Summary.class);
        if (cached.isPresent()) {
            return cached.get();
        }
        MapSqlParameterSource args = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("SELECT " + SUMS + " FROM sms_records WHERE 1 = 1");
        appendFilter(sql, args, f, true);
        Map<String, Object> sums = jdbc.queryForMap(sql.toString(), args);
        BigDecimal inflow = scale(toDecimal(sums.get("inflow")));
        BigDecimal outflow = scale(toDecimal(sums.get("outflow")));

        MapSqlParameterSource balanceArgs = new MapSqlParameterSource();
        StringBuilder latest = new StringBuilder(
                "SELECT balance FROM (SELECT bank_name, account_tail, balance, "
                        + "ROW_NUMBER() OVER (PARTITION BY bank_name, account_tail ORDER BY tx_date DESC, id DESC) rn "
                        + "FROM sms_records WHERE 1 = 1");
        appendFilter(latest, balanceArgs, new Filter(f.bank, f.tail, null, null, null, f.to, f.tails), true);
        latest.append(") b WHERE rn = 1");
        List<BigDecimal> balances = jdbc.query(latest.toString(), balanceArgs, (rs, n) -> rs.getBigDecimal(1));
        BigDecimal balance = balances.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        Summary summary = new Summary(inflow, outflow, scale(balance), balances.size());
        cache.put(cacheKey, summary, Duration.ofSeconds(15));
        return summary;
    }

    public List<Map<String, Object>> bankFlow(Map<String, String> q) {
        Filter f = filter(q, true);
        MapSqlParameterSource args = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("SELECT bank_name, " + SUMS
                + ", COUNT(DISTINCT account_tail) AS account_count FROM sms_records WHERE 1 = 1");
        appendFilter(sql, args, f, true);
        sql.append(" GROUP BY bank_name ORDER BY SUM(amount) DESC, bank_name LIMIT :limit");
        args.addValue("limit", Math.max(1, Math.min(100, Integer.parseInt(q.getOrDefault("limit", "20")))));
        return jdbc.query(sql.toString(), args, (r, i) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            BigDecimal in = scale(toDecimal(r.getObject("inflow")));
            BigDecimal out = scale(toDecimal(r.getObject("outflow")));
            row.put("bank_name", r.getString("bank_name"));
            row.put("inflow", in);
            row.put("outflow", out);
            row.put("net", scale(in.subtract(out)));
            row.put("account_count", r.getInt("account_count"));
            return row;
        });
    }

    public Map<String, Object> trend(Map<String, String> q) {
        Filter f = filter(q, true);
        MapSqlParameterSource args = new MapSqlParameterSource();
        StringBuilder sql = new StringBuilder("SELECT tx_date, " + SUMS + " FROM sms_records WHERE 1 = 1");
        appendFilter(sql, args, f, true);
        sql.append(" GROUP BY tx_date ORDER BY tx_date");
        boolean monthly = Set.of("quarter", "year").contains(q.getOrDefault("period", "month"));
        Map<String, BigDecimal[]> flows = new TreeMap<>();
        jdbc.query(sql.toString(), args, r -> {
            LocalDate date = r.getDate(1).toLocalDate();
            String label = monthly ? java.time.YearMonth.from(date).toString() : date.toString();
            BigDecimal[] sums = flows.computeIfAbsent(label, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            sums[0] = sums[0].add(toDecimal(r.getObject(2)));
            sums[1] = sums[1].add(toDecimal(r.getObject(3)));
        });
        Map<String, Object> option = new LinkedHashMap<>();
        option.put("tooltip", Map.of("trigger", "axis"));
        option.put("legend", Map.of("data", List.of("流入", "流出", "净现金流")));
        option.put("xAxis", Map.of("type", "category", "data", List.copyOf(flows.keySet())));
        option.put("yAxis", Map.of("type", "value"));
        option.put("series", List.of(
                Map.of("name", "流入", "type", "line", "data", flows.values().stream().map(a -> scale(a[0])).toList()),
                Map.of("name", "流出", "type", "line", "data", flows.values().stream().map(a -> scale(a[1])).toList()),
                Map.of("name", "净现金流", "type", "bar", "data", flows.values().stream().map(a -> scale(a[0].subtract(a[1]))).toList())));
        return option;
    }

    /** 在已有的 "WHERE 1 = 1" 之后追加过滤条件；withDate=false 时忽略日期范围。 */
    private void appendFilter(StringBuilder sql, MapSqlParameterSource args, Filter f, boolean withDate) {
        if (notBlank(f.bank)) {
            sql.append(" AND bank_name = :bankName");
            args.addValue("bankName", f.bank);
        }
        if (notBlank(f.tail)) {
            sql.append(" AND account_tail = :accountTail");
            args.addValue("accountTail", f.tail);
        }
        if (notBlank(f.direction)) {
            sql.append(" AND direction = :direction");
            args.addValue("direction", f.direction);
        }
        if (notBlank(f.source)) {
            sql.append(" AND source = :source");
            args.addValue("source", f.source);
        }
        if (f.tails != null) {
            if (f.tails.isEmpty()) {
                sql.append(" AND 1 = 0");
            } else {
                sql.append(" AND account_tail IN (:tails)");
                args.addValue("tails", f.tails);
            }
        }
        if (withDate) {
            appendRange(sql, args, f.from, f.to);
        }
    }

    private void appendRange(StringBuilder sql, MapSqlParameterSource args, LocalDate from, LocalDate to) {
        if (from != null) {
            sql.append(" AND tx_date >= :fromDate");
            args.addValue("fromDate", from);
        }
        if (to != null) {
            sql.append(" AND tx_date <= :toDate");
            args.addValue("toDate", to);
        }
    }

    private Filter filter(Map<String, String> q, boolean allowScope) {
        LocalDate from = DateTimes.parseDateOrNull(q.get("date_from"));
        LocalDate to = DateTimes.parseDateOrNull(q.get("date_to"));
        checkRange(from, to);
        String dir = q.get("direction");
        if (notBlank(dir) && !Set.of("in", "out").contains(dir)) {
            throw new IllegalArgumentException("方向须为 in 或 out");
        }
        List<String> tails = null;
        String scopeType = q.get("scope_type");
        String scopeId = q.get("scope_id");
        if (allowScope && (notBlank(scopeType) || notBlank(scopeId))) {
            tails = scopedTails(scopeType, scopeId);
        }
        return new Filter(q.get("bank_name"), q.get("account_tail"), dir, q.get("source"), from, to, tails);
    }

    private void checkRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("开始日期不能晚于结束日期");
        }
    }

    public List<String> resolveScopeTails(String type, String id) {
        return scopedTails(type, id);
    }

    private List<String> scopedTails(String type, String id) {
        if (!notBlank(id) || !("company".equals(type) || "branch".equals(type))) {
            throw new IllegalArgumentException("scope_type 须为 company/branch 且 scope_id 不能为空");
        }
        String target = id.trim().replaceFirst("^center_", "")
                .replaceFirst("^(company_|sub_branch_)", "").replaceFirst("^branch_branch_", "branch_");
        Set<String> tails = new TreeSet<>();
        for (JsonNode company : organization.path("companies")) {
            if ("company".equals(type) && sameId(company.path("id").asText(), target, "comp_")) {
                addTails(tails, company);
                for (JsonNode branch : company.path("branches")) {
                    addTails(tails, branch);
                }
            } else if ("branch".equals(type)) {
                for (JsonNode branch : company.path("branches")) {
                    if (sameId(branch.path("id").asText(), target, "branch_")) {
                        addTails(tails, branch);
                    }
                }
            }
        }
        return List.copyOf(tails);
    }

    private static boolean sameId(String actual, String target, String prefix) {
        return actual.equals(target) || actual.equals(prefix + target);
    }

    private static void addTails(Set<String> tails, JsonNode node) {
        for (JsonNode account : node.path("accounts")) {
            String tail = account.path("tail").asText("");
            if (tail.matches("\\d{4}")) {
                tails.add(tail);
            }
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static BigDecimal toDecimal(Object value) {
        if (value instanceof BigDecimal d) {
            return d;
        }
        return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
    }

    private static BigDecimal scale(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private record Filter(String bank, String tail, String direction, String source, LocalDate from, LocalDate to,
                          List<String> tails) {
        String cacheKey() {
            return String.join("|", String.valueOf(bank), String.valueOf(tail), String.valueOf(direction),
                    String.valueOf(source), String.valueOf(from), String.valueOf(to), String.valueOf(tails));
        }
    }
}
