package com.openloom.core.service.impl.log.export;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * 导出日期解析与统一时区时间边界计算（Asia/Shanghai）
 */
public final class LogExportDates {
    private static final Pattern DATE_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private LogExportDates() {
    }

    /**
     * 解析 yyyy-MM-dd 日期
     *
     * @param text  日期文本
     * @param field 字段名（错误提示）
     * @return 日期
     */
    public static LocalDate parse(String text, String field) {
        if (StringUtils.isEmpty(text) || !DATE_PATTERN.matcher(text).matches()) {
            throw new ArgumentException(field + "格式必须为 yyyy-MM-dd");
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new ArgumentException(field + "不是有效日期：" + text);
        }
    }

    /**
     * 当天开始时间（毫秒）
     *
     * @param date 日期
     * @return 毫秒时间戳
     */
    public static long startMillis(LocalDate date) {
        return date.atStartOfDay(LogFileLocator.ZONE).toInstant().toEpochMilli();
    }

    /**
     * 结束日期次日开始时间（毫秒，专用于右开过滤）
     *
     * @param date 结束日期
     * @return 毫秒时间戳
     */
    public static long endExclusiveMillis(LocalDate date) {
        return date.plusDays(1).atStartOfDay(LogFileLocator.ZONE).toInstant().toEpochMilli();
    }

    /**
     * 当前日期（Asia/Shanghai）
     *
     * @return 今天
     */
    public static LocalDate today() {
        return LocalDate.now(LogFileLocator.ZONE);
    }
}
