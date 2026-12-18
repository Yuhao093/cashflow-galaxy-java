package com.clashflow.cashflow.sms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.clashflow.cashflow.cache.CacheService;
import com.clashflow.cashflow.cache.RedisDistributedLock;
import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.sms.entity.SmsMonitorEvent;
import com.clashflow.cashflow.sms.entity.SmsRecord;
import com.clashflow.cashflow.sms.mapper.SmsRecordMapper;
import com.clashflow.cashflow.sms.parser.SmsParseResult;
import com.clashflow.cashflow.sms.parser.SmsParserEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 短信入库主流程：解析 → 账户映射 → 分布式锁（同账户串行）→ 唯一索引幂等写入 → 事件记录 → 看板缓存失效。
 * 数据库唯一键 uq_sms_dedup 是最终幂等保障，分布式锁用于减少同账户并发重复插入的数据库冲突。
 */
@Service
public class SmsIngestionService {

    private static final Logger log = LoggerFactory.getLogger(SmsIngestionService.class);

    private final SmsParserEngine parser = new SmsParserEngine();
    private final SmsTemplateService templates;
    private final SmsRecordMapper records;
    private final AccountDirectory accounts;
    private final SmsEventService events;
    private final RedisDistributedLock lock;
    private final CacheService cacheService;

    public SmsIngestionService(SmsTemplateService templates, SmsRecordMapper records,
                               AccountDirectory accounts, SmsEventService events,
                               RedisDistributedLock lock, CacheService cacheService) {
        this.templates = templates;
        this.records = records;
        this.accounts = accounts;
        this.events = events;
        this.lock = lock;
        this.cacheService = cacheService;
    }

    public Optional<SmsParseResult> parse(String content, LocalDateTime received) {
        if (content == null || content.isBlank() || content.length() > 2048) {
            throw new IllegalArgumentException("短信内容长度须为1–2048字符");
        }
        return parser.parse(content, received, templates.loadEnabled());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ApiResponse<?> ingest(String content, LocalDateTime received, String sender) {
        Optional<SmsParseResult> result = parse(content, received);
        SmsMonitorEvent event = new SmsMonitorEvent();
        event.setOriginalSms(content);
        event.setPreview(content.substring(0, Math.min(100, content.length())));
        String channel = sender == null ? "" : sender.trim();
        event.setSender(channel.substring(0, Math.min(64, channel.length())));
        if (result.isEmpty()) {
            event.setStatus("parse_fail");
            event.setMessage("短信格式未识别");
            events.push(event);
            return ApiResponse.error(1, "短信格式未识别，请检查模板规则");
        }
        SmsParseResult parsed = result.get();
        var account = accounts.resolve(parsed.accountTail(), parsed.bankHint());
        if (account == null) {
            event.setStatus("map_fail");
            event.setMessage("账户未配置或映射不唯一");
            event.setTail(parsed.accountTail());
            events.push(event);
            return ApiResponse.error(2, "账户未配置或映射不唯一", Map.of("parsed", parsed));
        }

        RedisDistributedLock.Handle handle =
                lock.tryLock("cashflow:lock:sms:" + parsed.accountTail(), Duration.ofSeconds(3));
        if (!handle.isAcquired()) {
            handle.close();
            return ApiResponse.error(429, "该账户短信正在处理中，请稍后重试");
        }
        try {
            SmsRecord row = new SmsRecord();
            row.setBankName(account.bankName());
            row.setAccountTail(parsed.accountTail());
            row.setAccountNo(account.accountNo());
            row.setBankId(account.bankId());
            row.setSubId(account.subId());
            row.setDirection(parsed.direction());
            row.setAmount(parsed.amount().setScale(2, RoundingMode.HALF_UP));
            row.setBalance(parsed.balance().setScale(2, RoundingMode.HALF_UP));
            row.setTxDate(parsed.date());
            String desc = parsed.description() == null ? "" : parsed.description();
            row.setDescription(desc.length() > 255 ? desc.substring(0, 255) : desc);
            row.setSource("sms");
            row.setCreatedAt(LocalDateTime.now());

            boolean duplicate = false;
            try {
                records.insert(row);
            } catch (DuplicateKeyException ex) {
                SmsRecord existing = records.selectOne(new LambdaQueryWrapper<SmsRecord>()
                        .eq(SmsRecord::getAccountTail, row.getAccountTail()).eq(SmsRecord::getTxDate, row.getTxDate())
                        .eq(SmsRecord::getDirection, row.getDirection()).eq(SmsRecord::getAmount, row.getAmount())
                        .eq(SmsRecord::getBalance, row.getBalance()));
                if (existing == null) {
                    throw ex;
                }
                row = existing;
                duplicate = true;
            }
            if (!duplicate) {
                event.setStatus("success");
                event.setMessage("流水已入库");
                event.setBank(row.getBankName());
                event.setTail(row.getAccountTail());
                event.setDirection(row.getDirection());
                event.setAmount(row.getAmount());
                event.setBalance(row.getBalance());
                event.setTxDate(row.getTxDate());
                event.setRule(parsed.rule());
                events.push(event);
                // Invalidate only committed inserts, never duplicates or rollbacks.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        cacheService.evictByPrefix("cashflow:v1:summary:");
                        cacheService.evictByPrefix("cashflow:v1:overview:");
                    }
                });
            }
            Map<String, Object> recordView = new LinkedHashMap<>();
            recordView.put("db_id", row.getId());
            recordView.put("duplicate", duplicate);
            recordView.put("account_tail", row.getAccountTail());
            recordView.put("bank_name", row.getBankName());
            recordView.put("direction", row.getDirection());
            recordView.put("amount", row.getAmount());
            recordView.put("balance", row.getBalance());
            recordView.put("tx_date", row.getTxDate());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("record", recordView);
            data.put("parsed", parsed);
            return ApiResponse.ok(duplicate ? "已接收（重复流水，已幂等跳过）" : "已接收并存储", data);
        } finally {
            // 锁须在事务提交后再释放，避免未提交的写入与下一个请求并发
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        handle.close();
                    }
                });
            } else {
                handle.close();
            }
        }
    }
}
