package com.openloom.core.service.impl.log.export;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/**
 * 进程日志事件行头解析器：识别 logback 文件 pattern 产生的级别+时间戳行头。
 */
public final class LogEventParser {
    /**
     * 行头正则：级别 + 时间戳 + PID 标记（pattern 末尾冒号前内容）
     */
    private static final Pattern HEADER = Pattern.compile(
            "^(TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\\s+(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}) #\\d+ ");
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final int PREFIX_BYTES = 256;

    private LogEventParser() {
    }

    /**
     * 解析行头时间戳
     *
     * @param line 一行原始字节（不含换行）
     * @return 毫秒时间戳；非行头返回 null
     */
    public static Long parseHeaderTime(byte[] line) {
        if (line == null || line.length == 0) {
            return null;
        }
        var len = Math.min(line.length, PREFIX_BYTES);
        var text = new String(line, 0, len, StandardCharsets.UTF_8);
        var matcher = HEADER.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        var local = LocalDateTime.parse(matcher.group(2), FORMATTER);
        return local.atZone(LogFileLocator.ZONE).toInstant().toEpochMilli();
    }
}
