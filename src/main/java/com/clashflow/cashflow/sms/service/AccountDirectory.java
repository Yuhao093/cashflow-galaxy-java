package com.clashflow.cashflow.sms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.clashflow.cashflow.sms.entity.Account;
import com.clashflow.cashflow.sms.mapper.AccountMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账户目录：尾号 → 开户行/银行编号映射。由 accounts 表确认归属，静态配置补充银行和组织标识，
 * 未登记、归属不唯一或银行不匹配均转人工核对，不自动开户。
 */
@Service
public class AccountDirectory {

    private static final Logger log = LoggerFactory.getLogger(AccountDirectory.class);

    private static final Map<String, String> BANK_ABBR = new LinkedHashMap<>();

    static {
        BANK_ABBR.put("工商银行", "icbc");
        BANK_ABBR.put("建设银行", "ccb");
        BANK_ABBR.put("农业银行", "abc");
        BANK_ABBR.put("中国银行", "boc");
        BANK_ABBR.put("招商银行", "cmb");
        BANK_ABBR.put("交通银行", "comm");
        BANK_ABBR.put("浦发银行", "spdb");
        BANK_ABBR.put("中信银行", "citic");
        BANK_ABBR.put("平安银行", "pab");
        BANK_ABBR.put("光大银行", "ceb");
        BANK_ABBR.put("兴业银行", "cib");
        BANK_ABBR.put("民生银行", "cmbc");
        BANK_ABBR.put("邮储银行", "psbc");
        BANK_ABBR.put("华夏银行", "hxb");
    }

    private final AccountMapper accountMapper;
    private final ObjectMapper objectMapper;
    private Map<String, AccountInfo> fileMap = Map.of();

    public record AccountInfo(String bankName, String bankId, String accountNo, String subId) {
    }

    public AccountDirectory(AccountMapper accountMapper, ObjectMapper objectMapper) {
        this.accountMapper = accountMapper;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void loadFileMap() {
        try (InputStream in = new ClassPathResource("data/sms_account_map.json").getInputStream()) {
            Map<String, Map<String, String>> raw = objectMapper.readValue(in, new TypeReference<>() {
            });
            Map<String, AccountInfo> loaded = new HashMap<>();
            raw.forEach((tail, entry) -> loaded.put(tail, new AccountInfo(
                    entry.getOrDefault("bank_name", ""),
                    entry.getOrDefault("bank_id", ""),
                    entry.getOrDefault("account_no", "****" + tail),
                    entry.getOrDefault("sub_id", ""))));
            this.fileMap = Map.copyOf(loaded);
        } catch (Exception ex) {
            log.warn("load sms_account_map.json failed: {}", ex.getMessage());
            this.fileMap = Map.of();
        }
    }

    public AccountInfo resolve(String tail, String bankHint) {
        if (tail == null || !tail.matches("[0-9]{4}")) return null;
        // The dedup key includes the tail, so ambiguous ownership must not be guessed.
        List<Account> rows = accountMapper.selectList(new LambdaQueryWrapper<Account>()
                .eq(Account::getTail, tail).last("LIMIT 2"));
        if (rows.size() > 1) return null;
        AccountInfo configured = fileMap.get(tail);
        String hint = bankHint == null ? "" : bankHint.trim();
        String bank = rows.isEmpty() ? (configured == null ? "" : configured.bankName()) : rows.get(0).getBankName();
        if (bank == null || bank.isBlank() || (!hint.isEmpty() && !bank.contains(hint))) return null;
        if (configured != null && configured.bankName().equals(bank)) return configured;
        return new AccountInfo(bank, inferBankId(bank, tail), "****" + tail, "");
    }

    static String inferBankId(String bankName, String tail) {
        if (bankName != null) {
            for (Map.Entry<String, String> entry : BANK_ABBR.entrySet()) {
                if (bankName.contains(entry.getKey())) {
                    return entry.getValue() + "_" + tail;
                }
            }
        }
        return "bank_" + tail;
    }

    public List<String> mappedTails() {
        return fileMap.keySet().stream().sorted().toList();
    }
}
