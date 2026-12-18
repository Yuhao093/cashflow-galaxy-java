package com.clashflow.cashflow.galaxy.service;

import com.clashflow.cashflow.galaxy.model.AccountMetric;
import com.clashflow.cashflow.sms.entity.Account;
import com.clashflow.cashflow.sms.mapper.AccountMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 星云图 ECharts option 构建，保持旧前端使用的节点 ID、node_type、metrics 和下钻字段。
 */
@Service
public class GalaxyGraphService {

    private static final String GOLD = "#FFD700";
    private static final String BLUE = "#00BFFF";
    private static final String RED = "#FF6347";
    private static final String TEAL = "#40E0D0";
    private static final String BANK_BLUE = "#6699ff";
    private static final String VIOLET = "#7B68EE";

    private final CashFlowQueries queries;
    private final AccountMapper accountMapper;
    private final JsonNode organization;

    public GalaxyGraphService(CashFlowQueries queries,
                             AccountMapper accountMapper,
                             ObjectMapper objectMapper,
                             @Value("${cashflow.organization:classpath:data/company_structure.json}") Resource resource)
            throws IOException {
        this.queries = queries;
        this.accountMapper = accountMapper;
        try (var input = resource.getInputStream()) {
            this.organization = objectMapper.readTree(input);
        }
    }

    public Map<String, Object> rootOption(LocalDate from, LocalDate to) {
        Context ctx = Context.load(accountMapper, queries, from, to);
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> links = new ArrayList<>();

        JsonNode root = organization.path("root");
        Metrics rootMetrics = ctx.aggregate(ctx.accounts.stream().map(Account::getTail).toList());
        String rootId = root.path("id").asText("group_root");

        nodes.add(hierarchicalNode(rootId, root.path("name").asText("演示集团"), "root", 0,
                scale(rootMetrics.balance, Math.max(1, Math.abs(rootMetrics.balance)), 72, 92),
                rootMetrics, GOLD, 50, "rgba(255,215,0,0.7)"));

        for (JsonNode company : organization.path("companies")) {
            String companyId = company.path("id").asText();
            String shortName = company.path("short").asText(company.path("name").asText(companyId));
            List<ResolvedAccount> companyAccounts = companyAccounts(company, ctx.accounts, shortName);
            Metrics metrics = ctx.aggregate(tails(companyAccounts));
            String color = metrics.net < 0 ? RED : BLUE;

            Map<String, Object> node = hierarchicalNode("company_" + companyId, shortName, "company", 1,
                    scale(metrics.balance, Math.max(1, Math.abs(rootMetrics.balance)), 46, 74),
                    metrics, color, 30,
                    metrics.net < 0 ? "rgba(255,99,71,0.5)" : "rgba(0,191,255,0.5)");
            node.put("full_name", company.path("name").asText(""));
            node.put("company_id", companyId);
            nodes.add(node);
            links.add(edge(rootId, "company_" + companyId, metrics.net, 0.7, 0.1));

            if (company.path("branches").isArray() && !company.path("branches").isEmpty()) {
                for (JsonNode branch : company.path("branches")) {
                    addBranch(ctx, companyId, branch, nodes, links);
                }
            } else {
                addBankNodes(ctx, companyAccounts, "company_" + companyId, "company", companyId,
                        nodes, links, 3, 4, 5);
            }
        }

        return graphOption(List.of("集团", "子公司", "分部", "银行", "盈余账户", "亏损账户"),
                List.of(GOLD, BLUE, TEAL, BANK_BLUE, VIOLET, RED), nodes, links, 520);
    }

    public Map<String, Object> subgraphOption(String entityType, String rawEntityId,
                                              LocalDate from, LocalDate to) {
        Context ctx = Context.load(accountMapper, queries, from, to);
        String entityId = normalizeEntityId(rawEntityId);
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> links = new ArrayList<>();

        if ("company".equals(entityType)) {
            JsonNode company = findCompany(entityId);
            if (company == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "公司不存在: " + rawEntityId);
            }
            String companyId = company.path("id").asText();
            String shortName = company.path("short").asText(company.path("name").asText(companyId));
            List<ResolvedAccount> accounts = companyAccounts(company, ctx.accounts, shortName);
            Metrics metrics = ctx.aggregate(tails(accounts));
            String color = metrics.net < 0 ? RED : BLUE;

            Map<String, Object> center = hierarchicalNode("center_" + companyId, shortName, "comp_root", 0,
                    scale(metrics.balance, Math.max(1, Math.abs(metrics.balance)), 60, 82),
                    metrics, color, 45,
                    metrics.net < 0 ? "rgba(255,99,71,0.65)" : "rgba(0,191,255,0.65)");
            center.put("company_id", companyId);
            nodes.add(center);

            if (company.path("branches").isArray() && !company.path("branches").isEmpty()) {
                for (JsonNode branch : company.path("branches")) {
                    String branchId = branch.path("id").asText();
                    String branchName = branch.path("name").asText(branchId);
                    List<ResolvedAccount> branchAccounts = resolveAccounts(
                            branch.path("accounts"), ctx.accounts, branchName);
                    Metrics branchMetrics = ctx.aggregate(tails(branchAccounts));
                    String branchColor = branchMetrics.net < 0 ? RED : TEAL;

                    Map<String, Object> branchNode = hierarchicalNode(
                            "sub_branch_" + branchId, branchName, "branch", 1,
                            scale(branchMetrics.balance, Math.max(1, Math.abs(metrics.balance)), 28, 46),
                            branchMetrics, branchColor, 20,
                            branchMetrics.net < 0 ? "rgba(255,99,71,0.45)" : "rgba(64,224,208,0.45)");
                    branchNode.put("branch_id", branchId);
                    branchNode.put("branch_name", branchName);
                    branchNode.put("company_id", companyId);
                    nodes.add(branchNode);
                    links.add(edge("center_" + companyId, "sub_branch_" + branchId,
                            branchMetrics.net, 0.7, 0.15));
                    addBankNodes(ctx, branchAccounts, "sub_branch_" + branchId, "branch", branchId,
                            nodes, links, 2, 3, 4);
                }
            } else {
                addBankNodes(ctx, accounts, "center_" + companyId, "company", companyId,
                        nodes, links, 2, 3, 4);
            }

            return graphOption(List.of("中心", "分部", "银行", "盈余账户", "亏损账户"),
                    List.of(GOLD, TEAL, BANK_BLUE, VIOLET, RED), nodes, links, 620);
        }

        if ("branch".equals(entityType)) {
            JsonNode company = null;
            JsonNode branch = null;
            for (JsonNode comp : organization.path("companies")) {
                for (JsonNode br : comp.path("branches")) {
                    if (sameId(br.path("id").asText(), entityId, "branch_")) {
                        company = comp;
                        branch = br;
                        break;
                    }
                }
                if (branch != null) break;
            }
            if (branch == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分部不存在: " + rawEntityId);
            }

            String companyId = company == null ? "" : company.path("id").asText();
            String branchId = branch.path("id").asText();
            String branchName = branch.path("name").asText(branchId);
            List<ResolvedAccount> accounts = resolveAccounts(branch.path("accounts"), ctx.accounts, branchName);
            Metrics metrics = ctx.aggregate(tails(accounts));
            String color = metrics.net < 0 ? RED : TEAL;

            Map<String, Object> center = hierarchicalNode("center_" + branchId, branchName, "branch_root", 0,
                    scale(metrics.balance, Math.max(1, Math.abs(metrics.balance)), 60, 82),
                    metrics, color, 40,
                    metrics.net < 0 ? "rgba(255,99,71,0.65)" : "rgba(64,224,208,0.65)");
            center.put("branch_id", branchId);
            center.put("branch_name", branchName);
            center.put("company_id", companyId);
            nodes.add(center);
            addBankNodes(ctx, accounts, "center_" + branchId, "branch", branchId,
                    nodes, links, 1, 2, 3);

            return graphOption(List.of("中心", "银行", "盈余账户", "亏损账户"),
                    List.of(GOLD, BANK_BLUE, VIOLET, RED), nodes, links, 620);
        }

        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "entity_type 仅支持 company/branch");
    }

    public Map<String, Object> drilldownOption(String bankName, String scopeType, String scopeId,
                                               LocalDate from, LocalDate to) {
        Context ctx = Context.load(accountMapper, queries, from, to);
        final List<String> scopeTails = (notBlank(scopeType) && notBlank(scopeId))
                ? queries.resolveScopeTails(scopeType, scopeId)
                : null;

        List<AccountMetric> rows = ctx.metricRows.stream()
                .filter(m -> !notBlank(bankName) || bankName.equals(m.getBankName()))
                .filter(m -> scopeTails == null || scopeTails.contains(nullToEmpty(m.getTail())))
                .toList();

        Map<String, Account> metadata = new LinkedHashMap<>();
        for (Account account : ctx.accounts) {
            metadata.put(accountKey(account.getBankName(), account.getTail()), account);
        }

        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> links = new ArrayList<>();
        double inflow = 0, outflow = 0, balance = 0, net = 0, maxBalance = 1;
        int count = 0, index = 0;

        for (AccountMetric metric : rows) {
            String tail = nullToEmpty(metric.getTail());
            Account meta = metadata.get(accountKey(metric.getBankName(), tail));
            double in = num(metric.getInflow());
            double out = num(metric.getOutflow());
            double bal = num(metric.getBalance());
            double accountNet = in - out;
            inflow += in;
            outflow += out;
            balance += bal;
            net += accountNet;
            count += metric.getTxCount();
            maxBalance = Math.max(maxBalance, Math.abs(bal));

            String companyShort = metric.getCompanyShort();
            String companyFull = "";
            String remark = "";
            if (meta != null) {
                companyFull = nullToEmpty(meta.getCompanyFull());
                remark = nullToEmpty(meta.getRemark());
                if (!notBlank(companyShort)) companyShort = nullToEmpty(meta.getCompanyShort());
            }

            String nodeId = "a_" + (notBlank(tail) ? tail : "idx" + index) + "_" + index++;
            Map<String, Object> metricsView = new LinkedHashMap<>();
            metricsView.put("bank_name", bankName);
            metricsView.put("account_no", notBlank(tail) ? "****" + tail : "未录入账号");
            metricsView.put("company_short", companyShort);
            metricsView.put("company_full", companyFull);
            metricsView.put("remark", remark);
            metricsView.put("balance", round2(bal));
            metricsView.put("inflow", round2(in));
            metricsView.put("outflow", round2(out));
            metricsView.put("net", round2(accountNet));
            metricsView.put("count", metric.getTxCount());

            Map<String, Object> node = baseNode(nodeId,
                    notBlank(tail) ? "****" + tail : "未录入账号", "account",
                    accountNet < 0 ? RED : VIOLET, scale(bal, maxBalance, 22, 65),
                    round2(bal), metricsView);
            node.put("account_id", tail);
            node.put("account_tail", tail);
            node.put("bank_name", bankName);
            node.put("company_short", companyShort);
            node.put("remark", remark);
            node.put("label", Map.of("show", true, "fontSize", 11, "color", "#eee"));
            node.put("itemStyle", itemStyle(accountNet < 0 ? RED : VIOLET, 22,
                    accountNet < 0 ? "rgba(255,99,71,0.6)" : "rgba(123,104,238,0.55)"));
            nodes.add(node);
            links.add(simpleEdge("bank_root", nodeId, accountNet < 0 ? RED : VIOLET));
        }

        Metrics bankMetrics = new Metrics(round2(inflow), round2(outflow), round2(balance), round2(net), count);
        Map<String, Object> bankView = bankMetrics.toMap();
        bankView.put("bank_name", bankName);
        Map<String, Object> root = baseNode("bank_root", displayBankName(bankName), "bank",
                net < 0 ? RED : BLUE, scale(balance, maxBalance, 58, 86), round2(balance), bankView);
        root.put("bank_name", bankName);
        root.put("label", Map.of("show", true, "fontWeight", "bold", "color", net < 0 ? RED : BLUE));
        root.put("itemStyle", itemStyle(net < 0 ? RED : BLUE, 38,
                net < 0 ? "rgba(255,99,71,0.6)" : "rgba(0,191,255,0.6)"));
        nodes.add(0, root);

        Map<String, Object> option = new LinkedHashMap<>();
        option.put("backgroundColor", "#0a0e27");
        option.put("tooltip", tooltip());
        Map<String, Object> series = baseSeries(nodes, links, List.of());
        series.put("label", Map.of("position", "bottom", "color", "#ddd"));
        series.put("lineStyle", Map.of("opacity", 0.8));
        series.put("animationDuration", 1200);
        option.put("series", List.of(series));
        return option;
    }

    private void addBranch(Context ctx, String companyId, JsonNode branch,
                           List<Map<String, Object>> nodes, List<Map<String, Object>> links) {
        String branchId = branch.path("id").asText();
        String branchName = branch.path("name").asText(branchId);
        List<ResolvedAccount> accounts = resolveAccounts(branch.path("accounts"), ctx.accounts, branchName);
        Metrics metrics = ctx.aggregate(tails(accounts));
        String color = metrics.net < 0 ? RED : TEAL;

        Map<String, Object> node = hierarchicalNode("branch_" + branchId, branchName, "branch", 2,
                scale(metrics.balance, Math.max(1, Math.abs(metrics.balance)), 28, 44),
                metrics, color, 20,
                metrics.net < 0 ? "rgba(255,99,71,0.45)" : "rgba(64,224,208,0.4)");
        node.put("branch_id", branchId);
        node.put("branch_name", branchName);
        node.put("company_id", companyId);
        nodes.add(node);
        links.add(edge("company_" + companyId, "branch_" + branchId, metrics.net, 0.6, 0.15));
        addBankNodes(ctx, accounts, "branch_" + branchId, "branch", branchId,
                nodes, links, 3, 4, 5);
    }

    private void addBankNodes(Context ctx, List<ResolvedAccount> accounts, String parentNodeId,
                              String parentType, String parentId,
                              List<Map<String, Object>> nodes, List<Map<String, Object>> links,
                              int bankCategory, int profitCategory, int lossCategory) {
        Map<String, List<ResolvedAccount>> groups = new LinkedHashMap<>();
        for (ResolvedAccount account : accounts) {
            groups.computeIfAbsent(account.bank(), k -> new ArrayList<>()).add(account);
        }

        int bankIndex = 0;
        for (Map.Entry<String, List<ResolvedAccount>> entry : groups.entrySet()) {
            String bankName = entry.getKey();
            List<ResolvedAccount> bankAccounts = entry.getValue();
            Metrics bankMetrics = ctx.aggregate(tails(bankAccounts));
            double maxAccountBalance = 1;
            for (ResolvedAccount account : bankAccounts) {
                maxAccountBalance = Math.max(maxAccountBalance, Math.abs(ctx.metric(account.tail()).balance));
            }
            double reference = Math.max(maxAccountBalance, Math.abs(bankMetrics.balance));
            double accountUpper = scale(maxAccountBalance, reference, 9, 26);
            double bankSize = Math.max(scale(bankMetrics.balance, reference, 16, 38), accountUpper + 2);
            String bankNodeId = "bank_" + parentNodeId + "_" + bankIndex++;
            String companyShort = bankAccounts.stream().map(ResolvedAccount::companyShort)
                    .filter(this::notBlank).findFirst().orElse("");

            Map<String, Object> metricsView = bankMetrics.toMap();
            metricsView.put("company_short", companyShort);
            metricsView.put("bank_name", bankName);
            metricsView.put("remark", "");

            Map<String, Object> bankNode = hierarchicalNode(bankNodeId, displayBankName(bankName),
                    "bank", bankCategory, bankSize, bankMetrics,
                    bankMetrics.net < 0 ? RED : BANK_BLUE, 12,
                    bankMetrics.net < 0 ? "rgba(255,99,71,0.4)" : "rgba(102,153,255,0.4)");
            bankNode.put("bank_name", bankName);
            bankNode.put("company_short", companyShort);
            bankNode.put("parent_type", parentType);
            bankNode.put("parent_id", parentId);
            bankNode.put("metrics", metricsView);
            nodes.add(bankNode);
            links.add(edge(parentNodeId, bankNodeId, bankMetrics.net, 0.5, 0.2));

            int accountIndex = 0;
            for (ResolvedAccount account : bankAccounts) {
                Metrics accountMetrics = ctx.metric(account.tail());
                boolean loss = accountMetrics.net < 0;
                String accountId = "acct_" + bankNodeId + "_" + accountIndex++;
                String label = notBlank(account.tail()) ? "****" + account.tail() : "未录入账号";

                Map<String, Object> accountView = accountMetrics.toMap();
                accountView.put("bank_name", bankName);
                accountView.put("company_short", account.companyShort());
                accountView.put("remark", nullToEmpty(account.remark()));
                accountView.put("account_no", label);

                Map<String, Object> accountNode = hierarchicalNode(accountId, label, "account",
                        loss ? lossCategory : profitCategory,
                        scale(accountMetrics.balance, reference, loss ? 10 : 9, loss ? 26 : 20),
                        accountMetrics, loss ? RED : VIOLET, loss ? 16 : 10,
                        loss ? "rgba(255,99,71,0.6)" : "rgba(123,104,238,0.45)");
                accountNode.put("bank_name", bankName);
                accountNode.put("company_short", account.companyShort());
                accountNode.put("remark", nullToEmpty(account.remark()));
                accountNode.put("account_tail", nullToEmpty(account.tail()));
                accountNode.put("sub_name", nullToEmpty(account.subName()));
                accountNode.put("parent_type", parentType);
                accountNode.put("parent_id", parentId);
                accountNode.put("metrics", accountView);
                accountNode.put("label", Map.of("show", false));
                nodes.add(accountNode);

                Map<String, Object> accountEdge = edge(bankNodeId, accountId,
                        accountMetrics.net, 0.4, 0.1);
                @SuppressWarnings("unchecked")
                Map<String, Object> lineStyle = (Map<String, Object>) accountEdge.get("lineStyle");
                lineStyle.put("opacity", 0.5);
                links.add(accountEdge);
            }
        }
    }

    private List<ResolvedAccount> companyAccounts(JsonNode company, List<Account> all, String owner) {
        List<ResolvedAccount> result = new ArrayList<>();
        if (company.path("branches").isArray() && !company.path("branches").isEmpty()) {
            for (JsonNode branch : company.path("branches")) {
                result.addAll(resolveAccounts(branch.path("accounts"), all,
                        branch.path("name").asText(owner)));
            }
        } else {
            result.addAll(resolveAccounts(company.path("accounts"), all, owner));
        }
        return result;
    }

    private List<ResolvedAccount> resolveAccounts(JsonNode structureAccounts, List<Account> all,
                                                 String ownerShort) {
        List<ResolvedAccount> result = new ArrayList<>();
        if (structureAccounts == null || !structureAccounts.isArray()) return result;

        for (JsonNode item : structureAccounts) {
            String bank = item.path("bank").asText("未知银行");
            String tail = item.path("tail").asText("");
            String subName = item.path("sub_name").asText(ownerShort);

            Optional<Account> match = all.stream()
                    .filter(a -> bankMatch(a.getBankName(), bank))
                    .filter(a -> !notBlank(tail) || tail.equals(nullToEmpty(a.getTail())))
                    .filter(a -> notBlank(tail) || !notBlank(subName) || companyNameMatch(a, subName))
                    .findFirst();

            match.ifPresent(account -> result.add(new ResolvedAccount(
                    nullToEmpty(account.getBankName()),
                    nullToEmpty(account.getTail()),
                    nullToEmpty(account.getCompanyShort()),
                    nullToEmpty(account.getCompanyFull()),
                    nullToEmpty(account.getRemark()),
                    subName)));
        }
        return result;
    }

    private boolean companyNameMatch(Account account, String token) {
        String left = normalizeOrg(nullToEmpty(account.getCompanyShort()) + account.getCompanyFull());
        String right = normalizeOrg(token);
        return !right.isBlank() && (left.contains(right) || right.contains(left));
    }

    private boolean bankMatch(String actual, String expected) {
        String a = normalizeBank(actual);
        String b = normalizeBank(expected);
        return !a.isBlank() && !b.isBlank() && (a.contains(b) || b.contains(a));
    }

    private String normalizeOrg(String value) {
        return nullToEmpty(value)
                .replaceAll("有限责任公司|股份有限公司|有限公司|分公司|科技|物流", "")
                .replaceAll("\\d+", "")
                .replaceAll("[\\s\\-_/（）()]+", "");
    }

    private String normalizeBank(String value) {
        return nullToEmpty(value).replaceAll("[\\s（）()\\-_股份有限公司有限责任公司]", "");
    }

    private JsonNode findCompany(String id) {
        for (JsonNode company : organization.path("companies")) {
            String actual = company.path("id").asText();
            if (sameId(actual, id, "comp_") || actual.equals("comp_" + id)) return company;
        }
        return null;
    }

    private boolean sameId(String actual, String target, String prefix) {
        return actual.equals(target) || actual.equals(prefix + target);
    }

    private String normalizeEntityId(String raw) {
        return nullToEmpty(raw).trim()
                .replaceFirst("^center_", "")
                .replaceFirst("^company_", "")
                .replaceFirst("^sub_branch_", "")
                .replaceFirst("^branch_branch_", "branch_");
    }

    private Map<String, Object> graphOption(List<String> names, List<String> colors,
                                            List<Map<String, Object>> nodes,
                                            List<Map<String, Object>> links, int repulsion) {
        List<Map<String, Object>> categories = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            categories.add(Map.of("name", names.get(i), "itemStyle", Map.of("color", colors.get(i))));
        }

        Map<String, Object> option = new LinkedHashMap<>();
        option.put("backgroundColor", "#0a0e27");
        option.put("tooltip", tooltip());
        option.put("legend", List.of(Map.of(
                "data", names,
                "textStyle", Map.of("color", "#bbb"),
                "top", "3%",
                "left", "center",
                "selectedMode", "multiple")));
        Map<String, Object> series = baseSeries(nodes, links, categories);
        series.put("force", Map.of("repulsion", repulsion, "edgeLength", List.of(80, 170), "gravity", 0.08));
        option.put("series", List.of(series));
        return option;
    }

    private Map<String, Object> baseSeries(List<Map<String, Object>> nodes,
                                           List<Map<String, Object>> links,
                                           List<Map<String, Object>> categories) {
        Map<String, Object> series = new LinkedHashMap<>();
        series.put("type", "graph");
        series.put("layout", "force");
        series.put("categories", categories);
        series.put("data", nodes);
        series.put("links", links);
        series.put("roam", true);
        series.put("focusNodeAdjacency", true);
        series.put("draggable", false);
        series.put("label", Map.of("position", "bottom", "color", "#ddd"));
        series.put("lineStyle", Map.of("opacity", 0.7));
        series.put("emphasis", Map.of("focus", "adjacency", "lineStyle", Map.of("width", 3)));
        series.put("animationDuration", 500);
        return series;
    }

    private Map<String, Object> hierarchicalNode(String id, String name, String type, int category,
                                                  double size, Metrics metrics, String color,
                                                  int shadowBlur, String shadowColor) {
        Map<String, Object> node = baseNode(id, name, type, size, metrics);
        node.put("category", category);
        node.put("label", Map.of("show", true,
                "fontSize", "root".equals(type) || "comp_root".equals(type) ? 13 : 11,
                "fontWeight", "root".equals(type) || "comp_root".equals(type) ? "bold" : "normal",
                "color", "#eee"));
        node.put("itemStyle", itemStyle(color, shadowBlur, shadowColor));
        return node;
    }

    private Map<String, Object> baseNode(String id, String name, String type,
                                          double size, Metrics metrics) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("name", name);
        node.put("node_type", type);
        node.put("symbolSize", round1(size));
        node.put("value", metrics.balance);
        node.put("metrics", metrics.toMap());
        return node;
    }

    private Map<String, Object> baseNode(String id, String name, String type, String color,
                                          double size, double value, Map<String, Object> metrics) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("id", id);
        node.put("name", name);
        node.put("node_type", type);
        node.put("symbolSize", round1(size));
        node.put("value", round2(value));
        node.put("metrics", metrics);
        node.put("color", color);
        return node;
    }

    private Map<String, Object> itemStyle(String color, int blur, String shadowColor) {
        Map<String, Object> style = new LinkedHashMap<>();
        style.put("color", color);
        style.put("shadowBlur", blur);
        style.put("shadowColor", shadowColor);
        return style;
    }

    private Map<String, Object> edge(String source, String target, double net,
                                     double baseWidth, double curveness) {
        String color = net >= 0 ? BLUE : RED;
        double width = Math.max(0.6, Math.min(2.5, Math.abs(net) / 8_000_000 + baseWidth));
        Map<String, Object> lineStyle = new LinkedHashMap<>();
        lineStyle.put("width", round1(width));
        lineStyle.put("color", color);
        lineStyle.put("curveness", curveness);
        lineStyle.put("opacity", 0.75);
        lineStyle.put("shadowBlur", 5);
        lineStyle.put("shadowColor", net >= 0 ? "rgba(0,191,255,0.5)" : "rgba(255,68,68,0.4)");

        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("source", source);
        edge.put("target", target);
        edge.put("lineStyle", lineStyle);
        return edge;
    }

    private Map<String, Object> simpleEdge(String source, String target, String color) {
        Map<String, Object> lineStyle = new LinkedHashMap<>();
        lineStyle.put("width", 0.7);
        lineStyle.put("color", color);
        lineStyle.put("curveness", 0.2);
        lineStyle.put("opacity", 0.7);
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("source", source);
        edge.put("target", target);
        edge.put("lineStyle", lineStyle);
        return edge;
    }

    private Map<String, Object> tooltip() {
        Map<String, Object> tooltip = new LinkedHashMap<>();
        tooltip.put("trigger", "item");
        tooltip.put("backgroundColor", "rgba(10,14,39,0.92)");
        tooltip.put("borderColor", BLUE);
        tooltip.put("textStyle", Map.of("color", "#eee"));
        return tooltip;
    }

    private List<String> tails(List<ResolvedAccount> accounts) {
        return accounts.stream().map(ResolvedAccount::tail).filter(this::notBlank).distinct().toList();
    }

    private double scale(double value, double maxValue, int minSize, int maxSize) {
        double max = Math.max(Math.abs(maxValue), 1e-9);
        double ratio = Math.min(1.0, Math.max(0.0, Math.abs(value) / max));
        return round1(minSize + (maxSize - minSize) * ratio);
    }

    private String displayBankName(String bankName) {
        String value = nullToEmpty(bankName).replace("银行", "").trim();
        return value.isBlank() ? nullToEmpty(bankName) : value;
    }

    private String accountKey(String bank, String tail) {
        return nullToEmpty(bank) + "|" + nullToEmpty(tail);
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private double num(BigDecimal value) {
        return value == null ? 0 : value.doubleValue();
    }

    private double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private double round1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private record ResolvedAccount(String bank, String tail, String companyShort,
                                   String companyFull, String remark, String subName) {
    }

    private static final class Context {
        private final List<Account> accounts;
        private final List<AccountMetric> metricRows;
        private final Map<String, AccountMetric> metrics = new LinkedHashMap<>();

        private Context(List<Account> accounts, List<AccountMetric> metricRows) {
            this.accounts = accounts;
            this.metricRows = metricRows;
            for (AccountMetric metric : metricRows) {
                if (metric.getTail() != null && !metric.getTail().isBlank()) {
                    metrics.put(metric.getTail(), metric);
                }
            }
        }

        private static Context load(AccountMapper mapper, CashFlowQueries queries,
                                    LocalDate from, LocalDate to) {
            return new Context(mapper.selectList(null), queries.accountMetrics(from, to));
        }

        private Metrics metric(String tail) {
            AccountMetric metric = metrics.get(tail);
            if (metric == null) return Metrics.zero();
            double in = metric.getInflow() == null ? 0 : metric.getInflow().doubleValue();
            double out = metric.getOutflow() == null ? 0 : metric.getOutflow().doubleValue();
            double balance = metric.getBalance() == null ? 0 : metric.getBalance().doubleValue();
            return new Metrics(
                    BigDecimal.valueOf(in).setScale(2, RoundingMode.HALF_UP).doubleValue(),
                    BigDecimal.valueOf(out).setScale(2, RoundingMode.HALF_UP).doubleValue(),
                    BigDecimal.valueOf(balance).setScale(2, RoundingMode.HALF_UP).doubleValue(),
                    metric.getNet().doubleValue(),
                    metric.getTxCount());
        }

        private Metrics aggregate(Collection<String> tails) {
            double in = 0, out = 0, balance = 0, net = 0;
            int count = 0;
            for (String tail : tails) {
                Metrics metric = metric(tail);
                in += metric.inflow;
                out += metric.outflow;
                balance += metric.balance;
                net += metric.net;
                count += metric.count;
            }
            return new Metrics(round(in), round(out), round(balance), round(net), count);
        }

        private static double round(double value) {
            return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
        }
    }

    private record Metrics(double inflow, double outflow, double balance, double net, int count) {
        private static Metrics zero() {
            return new Metrics(0, 0, 0, 0, 0);
        }

        private Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("inflow", inflow);
            map.put("outflow", outflow);
            map.put("balance", balance);
            map.put("net", net);
            map.put("count", count);
            return map;
        }
    }
}
