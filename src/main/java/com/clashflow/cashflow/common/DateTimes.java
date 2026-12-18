package com.clashflow.cashflow.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

public final class DateTimes {

    private static final DateTimeFormatter SPACE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private DateTimes() {
    }

    /**
     * 兼容 ISO8601（2026-01-02T03:04:05.123Z）与「yyyy-MM-dd HH:mm:ss」两种入参。
     */
    public static LocalDateTime parseRef(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDateTime.now();
        }
        String s = raw.trim().replace(' ', 'T');
        try {
            return java.time.OffsetDateTime.parse(s).atZoneSameInstant(java.time.ZoneId.of("Asia/Shanghai")).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            try { return LocalDateTime.parse(s); }
            catch (DateTimeParseException invalid) { throw new IllegalArgumentException("接收时间格式无效"); }
        }
    }

    public static LocalDate parseDateOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim().substring(0, 10));
        } catch (Exception ex) {
            throw new IllegalArgumentException("日期格式应为 YYYY-MM-DD: " + raw);
        }
    }

    public static String format(LocalDateTime value) {
        return value == null ? "" : value.format(SPACE_FORMAT);
    }

    public static String format(LocalDate value) {
        return value == null ? "" : value.toString();
    }
}
