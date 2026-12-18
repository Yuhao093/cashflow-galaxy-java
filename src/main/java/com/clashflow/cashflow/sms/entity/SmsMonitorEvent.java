package com.clashflow.cashflow.sms.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("sms_monitor_events")
public class SmsMonitorEvent {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String status;

    private String message;

    private String preview;

    private String originalSms;

    private String sender;

    private String bank;

    private String tail;

    private String direction;

    private BigDecimal amount;

    private BigDecimal balance;

    private LocalDate txDate;

    private String rule;

    private LocalDateTime createdAt;

    private LocalDateTime clearedAt;
}
