package com.clashflow.cashflow.sms.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sms_template_rule")
public class SmsTemplateRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String senderKeyword;

    private String patternText;

    /** JSON 数组字符串，与正则捕获组顺序一一对应 */
    private String groupsJson;

    private Boolean isEnabled;

    private Integer sortOrder;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
