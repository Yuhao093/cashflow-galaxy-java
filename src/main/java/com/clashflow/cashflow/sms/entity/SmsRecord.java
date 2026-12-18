package com.clashflow.cashflow.sms.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("sms_records")
public class SmsRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String bankName;

    private String accountTail;

    private String accountNo;

    private String bankId;

    private String subId;

    /** in / out */
    private String direction;

    private BigDecimal amount;

    private BigDecimal balance;

    private LocalDate txDate;

    private String description;

    private String source;

    private LocalDateTime createdAt;
}
