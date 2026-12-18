package com.clashflow.cashflow.sms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.clashflow.cashflow.common.DateTimes;
import com.clashflow.cashflow.sms.entity.SmsMonitorEvent;
import com.clashflow.cashflow.sms.mapper.SmsMonitorEventMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SmsEventService {

    private final SmsMonitorEventMapper mapper;

    public SmsEventService(SmsMonitorEventMapper mapper) {
        this.mapper = mapper;
    }

    public void push(SmsMonitorEvent event) {
        if (event.getCreatedAt() == null) {
            event.setCreatedAt(LocalDateTime.now());
        }
        if (event.getStatus() == null || event.getStatus().isBlank()) {
            event.setStatus("unknown");
        }
        mapper.insert(event);
    }

    public List<Map<String, Object>> list(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        List<SmsMonitorEvent> rows = mapper.selectList(new LambdaQueryWrapper<SmsMonitorEvent>()
                .isNull(SmsMonitorEvent::getClearedAt)
                .orderByDesc(SmsMonitorEvent::getId)
                .last("LIMIT " + safeLimit));
        List<Map<String, Object>> views = new ArrayList<>(rows.size());
        for (SmsMonitorEvent row : rows) {
            views.add(toView(row));
        }
        return views;
    }

    public boolean clear(long eventId) {
        int updated = mapper.update(null, new LambdaUpdateWrapper<SmsMonitorEvent>()
                .eq(SmsMonitorEvent::getId, eventId)
                .isNull(SmsMonitorEvent::getClearedAt)
                .set(SmsMonitorEvent::getClearedAt, LocalDateTime.now()));
        return updated > 0;
    }

    private Map<String, Object> toView(SmsMonitorEvent row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", row.getId());
        view.put("time", DateTimes.format(row.getCreatedAt()));
        view.put("status", nullToEmpty(row.getStatus()));
        view.put("message", nullToEmpty(row.getMessage()));
        view.put("preview", nullToEmpty(row.getPreview()));
        view.put("original_sms", nullToEmpty(row.getOriginalSms()));
        view.put("sender", nullToEmpty(row.getSender()));
        view.put("bank", nullToEmpty(row.getBank()));
        view.put("tail", nullToEmpty(row.getTail()));
        view.put("direction", nullToEmpty(row.getDirection()));
        view.put("amount", row.getAmount() == null ? BigDecimal.ZERO : row.getAmount());
        view.put("balance", row.getBalance() == null ? BigDecimal.ZERO : row.getBalance());
        view.put("tx_date", DateTimes.format(row.getTxDate()));
        view.put("rule", nullToEmpty(row.getRule()));
        return view;
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
