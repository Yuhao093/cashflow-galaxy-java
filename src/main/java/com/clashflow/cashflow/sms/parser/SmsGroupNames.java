package com.clashflow.cashflow.sms.parser;

import java.util.List;
import java.util.Map;

/**
 * 模板组名常量与方向词映射。
 */
public final class SmsGroupNames {

    public static final String TAIL = "tail";
    public static final String DAY = "day";
    public static final String MONTH = "_month";
    public static final String DIRECTION = "direction";
    public static final String DESC = "desc";
    public static final String AMOUNT = "amount";
    public static final String BALANCE = "balance";

    public static final List<String> REQUIRED = List.of(TAIL, DIRECTION, AMOUNT, BALANCE);
    public static final List<String> ALLOWED = List.of(TAIL, DAY, MONTH, "hms", "_hour", "_minute",
            "channel", DIRECTION, DESC, AMOUNT, BALANCE);

    public static final List<String> BANK_KEYWORDS = List.of(
            "演示银行A", "演示银行B", "演示银行C", "工商银行", "建设银行", "农业银行", "中国银行", "招商银行", "交通银行", "浦发银行",
            "中信银行", "平安银行", "光大银行", "华夏银行", "兴业银行", "民生银行", "邮储银行");

    /** 组名别名 → 规范组名 */
    public static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("account_tail", TAIL), Map.entry("acct_tail", TAIL), Map.entry("tail_no", TAIL),
            Map.entry("card_tail", TAIL), Map.entry("last4", TAIL), Map.entry("account", TAIL),
            Map.entry("account_no", TAIL), Map.entry("card", TAIL), Map.entry("尾号", TAIL),
            Map.entry("dir", DIRECTION), Map.entry("type", DIRECTION), Map.entry("flow", DIRECTION),
            Map.entry("收支", DIRECTION), Map.entry("交易方向", DIRECTION),
            Map.entry("amt", AMOUNT), Map.entry("money", AMOUNT), Map.entry("金额", AMOUNT),
            Map.entry("交易金额", AMOUNT),
            Map.entry("bal", BALANCE), Map.entry("余额", BALANCE), Map.entry("可用余额", BALANCE),
            Map.entry("账户余额", BALANCE),
            Map.entry("memo", DESC), Map.entry("remark", DESC), Map.entry("备注", DESC));

    /** 方向词 → in/out */
    public static final Map<String, String> DIRECTION_MAP = Map.ofEntries(
            Map.entry("收入", "in"), Map.entry("转入", "in"), Map.entry("入账", "in"),
            Map.entry("存入", "in"), Map.entry("汇入", "in"), Map.entry("收到", "in"),
            Map.entry("支出", "out"), Map.entry("转出", "out"), Map.entry("扣款", "out"),
            Map.entry("支取", "out"), Map.entry("取款", "out"), Map.entry("付出", "out"),
            Map.entry("汇出", "out"));

    private SmsGroupNames() {
    }
}
