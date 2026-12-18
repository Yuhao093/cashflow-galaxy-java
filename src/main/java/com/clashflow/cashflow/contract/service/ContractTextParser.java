package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合同文本抽取与结构化正则识别。
 *
 * <p>当前 Java 版优先支持可复制文本 PDF、TXT 和 Markdown；扫描件 OCR 尚未内置，
 * 会返回空文本警告，由前端转人工录入，避免伪装成已完成 OCR。</p>
 */
@Component
public class ContractTextParser {

    private static final Pattern MONEY_WITH_SYMBOL = Pattern.compile(
            "[￥¥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元?");
    private static final Pattern MONEY_WITH_YUAN = Pattern.compile(
            "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元");
    private static final Pattern WEAK_NUMBER = Pattern.compile(
            "[1-9][0-9,]{2,}(?:\\.[0-9]{1,2})?");
    private static final Pattern DATE = Pattern.compile(
            "(\\d{4})\\s*[-年/.]\\s*(\\d{1,2})\\s*[-月/.]\\s*(\\d{1,2})");
    private static final Pattern ACCOUNT = Pattern.compile("([0-9]{8,30})");
    private static final Set<String> WEAK_KEYWORDS = Set.of(
            "金额", "价税", "税额", "合计", "支付", "付款", "收款", "合同款", "人民币");
    private static final Set<String> ENTITY_STOP_WORDS = Set.of(
            "住所", "地址", "联系人", "联系方式", "电话", "开户", "银行", "账号", "税号", "签订", "日期", "项目联系人");

    public ParseResult parse(String fileName, byte[] bytes, Integer maxPages) {
        if (bytes == null || bytes.length == 0) {
            throw new BizException(400, "上传文件为空");
        }
        String name = fileName == null ? "" : fileName.toLowerCase();
        int pageLimit = maxPages == null || maxPages <= 0 ? 12 : Math.min(maxPages, 999);

        String fullText;
        int totalPages;
        try {
            if (name.endsWith(".pdf")) {
                try (PDDocument document = Loader.loadPDF(bytes)) {
                    totalPages = document.getNumberOfPages();
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setStartPage(1);
                    stripper.setEndPage(Math.max(1, Math.min(totalPages, pageLimit)));
                    fullText = stripper.getText(document);
                }
            } else if (name.endsWith(".txt") || name.endsWith(".md")) {
                fullText = new String(bytes, StandardCharsets.UTF_8);
                totalPages = 1;
            } else {
                throw new BizException(400, "当前Java解析器仅支持文本PDF、TXT或Markdown文件");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(400, "文件解析失败：" + rootMessage(e));
        }

        String normalized = fullText == null ? "" : fullText.trim();
        Map<String, Object> info = extractContractInfo(normalized);
        List<Map<String, Object>> candidates = extractAmountCandidates(normalized);
        List<String> moneySentences = extractMoneySentences(normalized);
        String warning = "";
        if (normalized.isBlank()) {
            warning = "未提取到可复制文本，可能是扫描件或图片型PDF；当前Java版暂未内置OCR，请人工核对录入。";
        } else if (candidates.isEmpty()) {
            warning = "未通过金额规则识别到候选款项，请人工补充。";
        }

        return new ParseResult(totalPages, normalized, info, candidates, moneySentences, warning);
    }

    public Map<String, Object> extractContractInfo(String fullText) {
        List<String> lines = new ArrayList<>();
        for (String raw : String.valueOf(fullText == null ? "" : fullText).split("\\R")) {
            String line = cleanText(raw);
            if (!line.isEmpty()) lines.add(line);
        }

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("title", extractTitle(lines));
        info.put("project_name", extractProjectName(lines));
        info.put("party_a", extractParty(lines, "甲"));
        info.put("party_b", extractParty(lines, "乙"));
        info.put("part_b_account", extractAccount(lines));
        info.put("start_date", null);
        info.put("end_date", null);
        return info;
    }

    public List<Map<String, Object>> extractAmountCandidates(String fullText) {
        String text = String.valueOf(fullText == null ? "" : fullText);
        String[] sentences = text.split("(?<=[。！？；\\n])");
        List<Map<String, Object>> candidates = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (int index = 0; index < sentences.length; index++) {
            String sentence = formatClause(sentences[index]);
            if (sentence.isBlank()) continue;

            List<AmountMatch> matches = new ArrayList<>();
            collectMatches(MONEY_WITH_SYMBOL, sentence, 1, matches);
            collectMatches(MONEY_WITH_YUAN, sentence, 1, matches);

            if (matches.isEmpty() && containsWeakKeyword(sentence) && !isIdentifierSentence(sentence)) {
                Matcher matcher = WEAK_NUMBER.matcher(sentence);
                while (matcher.find()) {
                    String numeric = matcher.group();
                    // 弱数字规则只用于缺“元/￥”的金额；账号、税号、合同编号等长标识不能作为金额。
                    if (numeric.replace(",", "").length() >= 10) continue;
                    addAmountMatch(matcher.group(), numeric, matches);
                }
            }

            for (AmountMatch match : matches) {
                double amount = parseAmount(match.numericText());
                if (amount <= 0) continue;
                String key = amount + "|" + sentence;
                if (!seen.add(key)) continue;

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("raw_amount", match.raw());
                item.put("amount", amount);
                item.put("sentence", sentence);
                item.put("remark", sentence);
                item.put("sentence_index", index);
                item.put("bill_type", sentence.contains("应收") ? "receivable" : "payable");
                item.put("due_date", extractDueDate(sentence));
                item.put("lifecycle_status", "pending");
                candidates.add(item);
            }
        }
        return candidates.stream().limit(200).toList();
    }

    private void collectMatches(Pattern pattern, String sentence, int group, List<AmountMatch> output) {
        Matcher matcher = pattern.matcher(sentence);
        while (matcher.find()) {
            String numeric = matcher.groupCount() >= group ? matcher.group(group) : matcher.group();
            addAmountMatch(matcher.group(), numeric, output);
        }
    }

    private void addAmountMatch(String raw, String numeric, List<AmountMatch> output) {
        if (numeric != null && !numeric.isBlank()) output.add(new AmountMatch(raw, numeric));
    }

    private List<String> extractMoneySentences(String text) {
        List<String> result = new ArrayList<>();
        for (String sentence : text.split("(?<=[。！？；\\n])")) {
            String formatted = formatClause(sentence);
            if (formatted.isBlank()) continue;
            if (MONEY_WITH_SYMBOL.matcher(formatted).find() || MONEY_WITH_YUAN.matcher(formatted).find()) {
                result.add(formatted);
                if (result.size() >= 50) break;
            }
        }
        return result;
    }

    private String extractTitle(List<String> lines) {
        for (int i = 0; i < Math.min(25, lines.size()); i++) {
            String s = normalize(lines.get(i));
            if (s.length() >= 6 && s.length() <= 40
                    && (s.contains("合同") || s.contains("协议"))
                    && !s.contains("民法典") && !s.contains("中华人民共和国")
                    && !s.contains("合同编号") && !s.contains("编号")) {
                return s;
            }
        }
        return "";
    }

    private String extractProjectName(List<String> lines) {
        for (int i = 0; i < Math.min(35, lines.size()); i++) {
            String s = normalize(lines.get(i));
            if (s.equals("项目名称") || s.equals("项目名称:")) {
                for (int j = i + 1; j < Math.min(i + 4, lines.size()); j++) {
                    String candidate = cleanEntity(normalize(lines.get(j)));
                    if (candidate.contains("项目") && candidate.length() >= 4 && candidate.length() <= 40) {
                        return candidate;
                    }
                }
            }
            Matcher m = Pattern.compile("^项目名称[:：](.+)$").matcher(s);
            if (m.matches()) {
                String candidate = cleanEntity(m.group(1));
                if (candidate.contains("项目") && candidate.length() >= 4 && candidate.length() <= 40) {
                    return candidate;
                }
            }
        }
        return "";
    }

    private String extractParty(List<String> lines, String marker) {
        for (int i = 0; i < Math.min(80, lines.size()); i++) {
            String s = normalize(lines.get(i));
            Matcher inline = Pattern.compile("^" + marker + "方[:：](.+)$").matcher(s);
            if (inline.matches()) {
                String candidate = cleanEntity(inline.group(1));
                if (isCompanyLike(candidate)) return candidate;
            }

            if (s.equals(marker + "方") || s.equals(marker + "方:") || s.equals(marker)) {
                for (int j = i + 1; j < Math.min(i + 4, lines.size()); j++) {
                    String candidate = cleanEntity(normalize(lines.get(j)));
                    if (isCompanyLike(candidate)) return candidate;
                }
            }

            if (s.equals(marker) && i + 1 < lines.size()) {
                Matcher next = Pattern.compile("^方[:：](.+)$").matcher(normalize(lines.get(i + 1)));
                if (next.matches()) {
                    String candidate = cleanEntity(next.group(1));
                    if (isCompanyLike(candidate)) return candidate;
                }
            }
        }
        return "";
    }

    private String extractAccount(List<String> lines) {
        for (int i = 0; i < Math.min(60, lines.size()); i++) {
            String s = normalize(lines.get(i));
            if (!s.contains("账号") && !s.contains("账户") && !s.contains("收款")) continue;
            Matcher matcher = ACCOUNT.matcher(s);
            if (matcher.find()) {
                String account = matcher.group(1);
                return account.length() >= 4 ? account.substring(account.length() - 4) : account;
            }
        }
        return "";
    }

    private String extractDueDate(String sentence) {
        boolean dateRelevant = sentence.contains("付款") || sentence.contains("支付")
                || sentence.contains("到期") || sentence.contains("截止") || sentence.contains("前");
        if (!dateRelevant) return "";
        Matcher matcher = DATE.matcher(sentence);
        String last = "";
        while (matcher.find()) {
            try {
                LocalDate date = LocalDate.of(
                        Integer.parseInt(matcher.group(1)),
                        Integer.parseInt(matcher.group(2)),
                        Integer.parseInt(matcher.group(3)));
                last = date.toString();
            } catch (Exception ignored) {
                // 合同中可能出现非法日期片段，跳过即可。
            }
        }
        return last;
    }

    private boolean containsWeakKeyword(String sentence) {
        for (String keyword : WEAK_KEYWORDS) {
            if (sentence.contains(keyword)) return true;
        }
        return false;
    }

    private boolean isIdentifierSentence(String sentence) {
        return sentence.contains("账号") || sentence.contains("账户") || sentence.contains("开户行")
                || sentence.contains("税号") || sentence.contains("统一社会信用代码")
                || sentence.contains("合同编号") || sentence.contains("编号：");
    }

    private boolean isCompanyLike(String value) {
        if (value == null || value.length() < 4 || value.length() > 40) return false;
        if (value.contains("支付") || value.contains("方式") || value.contains("时间")
                || value.contains("条") || value.contains("款") || value.contains("项目实施费用")
                || value.contains("知识产权")) {
            return false;
        }
        return value.contains("公司") || value.contains("集团") || value.contains("股份")
                || value.contains("有限") || value.contains("研究院") || value.contains("大学");
    }

    private String cleanEntity(String value) {
        String result = value == null ? "" : value.replaceAll("^[：:，,。;；\\-\\s]+", "");
        for (String stop : ENTITY_STOP_WORDS) {
            int index = result.indexOf(stop);
            if (index >= 0) result = result.substring(0, index);
        }
        return result.replaceAll("[ :：,，。；;（）()]+$", "").replaceAll("\\s+", "");
    }

    private String normalize(String value) {
        return value == null ? "" : value.replace("^", "").replaceAll("\\s+", "").trim();
    }

    private String cleanText(String value) {
        return value == null ? "" : value.replace('\u00a0', ' ').trim();
    }

    private String formatClause(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s+", " ").trim();
    }

    private double parseAmount(String raw) {
        String numeric = String.valueOf(raw == null ? "" : raw)
                .replace("￥", "").replace("¥", "").replace("元", "")
                .replace(",", "").replace("，", "").replace(" ", "").trim();
        try {
            return Math.round(Double.parseDouble(numeric) * 100.0) / 100.0;
        } catch (Exception e) {
            return 0;
        }
    }

    private String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private record AmountMatch(String raw, String numericText) {
    }

    public record ParseResult(int totalPages,
                             String fullText,
                             Map<String, Object> contractInfo,
                             List<Map<String, Object>> candidates,
                             List<String> moneySentences,
                             String warning) {
    }
}
