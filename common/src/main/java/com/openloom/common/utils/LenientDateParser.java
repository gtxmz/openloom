package com.openloom.common.utils;

import java.text.ParseException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 宽松日期/时间解析器：把常见的文本日期自动识别为 {@link Date}。
 *
 * <p>覆盖范围：ISO 家族、长度固定的日期时间格式族（含毫秒/纳秒截断、逗号分隔毫秒）、
 * 变长日期（{@code yyyy-M-d}、{@code yyyy/M/d}、{@code yyyy.M.d} 及可选时间）、
 * 紧凑纯数字（{@code yyyyMMdd}、{@code yyyyMMddHHmmss}）、带偏移量的紧凑格式、
 * 纯时间文本与 10 位秒/13 位毫秒时间戳。无时区信息时按系统时区解释。</p>
 *
 */
public final class LenientDateParser {

    private static final ZoneId SYSTEM_ZONE = ZoneId.systemDefault();
    private static final Map<String, DateTimeFormatter> FORMATTER_CACHE = new ConcurrentHashMap<>();
    private static final Map<Integer, List<DateTimeFormatter>> LENGTH_BUCKETS = new HashMap<>();
    private static final List<DateTimeFormatter> VARIABLE_FORMATTERS = new ArrayList<>();

    private static final DateTimeFormatter[] COMMON_FORMATTERS = {
            DateTimeFormatter.ISO_LOCAL_DATE_TIME, DateTimeFormatter.ISO_DATE_TIME,
            DateTimeFormatter.ISO_INSTANT, DateTimeFormatter.ISO_ZONED_DATE_TIME,
            DateTimeFormatter.ISO_OFFSET_DATE_TIME, DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ISO_DATE, DateTimeFormatter.ISO_LOCAL_TIME,
            DateTimeFormatter.ISO_TIME, DateTimeFormatter.RFC_1123_DATE_TIME
    };

    private static final String[] PATTERNS = {
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",

            "yyyy-MM-dd HH:mm:ss.SSS",
            "yyyy-MM-dd HH:mm:ss,SSS",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy.MM.dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss.S",
            "yyyy-MM-dd HH:mm",
            "yyyy/MM/dd HH:mm",
            "yyyy.MM.dd HH:mm",
            "yyyy-MM-dd",
            "yyyy/MM/dd",
            "yyyy.MM.dd",

            "yyyy-M-d H:m:s",
            "yyyy/M/d H:m:s",
            "yyyy.M.d H:m:s",
            "yyyy-M-d",
            "yyyy/M/d",
            "yyyy.M.d",

            "yyyyMMddHHmmssSSSZ",
            "yyyyMMddHHmmssSSS",
            "yyyyMMddHHmmss",
            "yyyyMMdd",

            "yyyy-MM-dd'T'HH:mm:ss+HH:mm",

            "HH:mm:ss",
            "HH:mm:ss.SSS",
            "HH:mm:ss.SSSSSS",
            "HH:mm:ssXXX",
            "HH:mm:ss.SSS+HH:mm",
            "HH时mm分ss秒",

            "H:m:s",
            "H:m"
    };

    static {
        for (String pattern : PATTERNS) {
            DateTimeFormatter formatter = formatter(pattern);
            if (isVariableLength(pattern)) {
                VARIABLE_FORMATTERS.add(formatter);
            } else {
                int len = pattern.replace("'", "").length();
                LENGTH_BUCKETS.computeIfAbsent(len, _ -> new ArrayList<>()).add(formatter);
            }
        }
    }

    private LenientDateParser() {
    }

    private static boolean isVariableLength(String pattern) {
        String clean = pattern.replaceAll("'[^']*'", "");
        return clean.matches(".*\\b[Mdhms]\\b.*") || clean.contains("-M-") ||
                clean.contains("/M/") || clean.contains(".M.") || clean.contains("-d") ||
                clean.contains("/d") || clean.contains(".d");
    }

    /**
     * 解析文本日期，无法识别时返回 null
     *
     * @param text 文本日期
     * @return 解析结果；空文本或无法识别时为 null
     */
    public static Date parseQuietly(String text) {
        try {
            return parse(text);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析文本日期
     *
     * @param text 文本日期
     * @return 解析结果；空文本时为 null
     * @throws ParseException 无法识别时抛出
     */
    public static Date parse(String text) throws ParseException {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int len = trimmed.length();
        Date result;
        if ((result = parseFixedLength(trimmed, len)) != null) {
            return result;
        }
        if ((result = parseSpecial(trimmed, len)) != null) {
            return result;
        }
        if ((result = parseSmart(trimmed)) != null) {
            return result;
        }
        if ((result = parseByFormatters(trimmed, len)) != null) {
            return result;
        }
        if (isNumeric(trimmed)) {
            return parseTimestamp(trimmed);
        }
        throw new ParseException("Unsupported date format: " + trimmed, 0);
    }

    private static Date parseFixedLength(String s, int len) {
        try {
            boolean b = s.charAt(4) == '-' && s.charAt(7) == '-';
            switch (len) {
                case 19:
                    if (b) {
                        if (s.charAt(10) == ' ') {
                            LocalDateTime dateTime = LocalDateTime.of(
                                    digits(s, 0, 4), digits(s, 5, 7), digits(s, 8, 10),
                                    digits(s, 11, 13), digits(s, 14, 16), digits(s, 17, 19));
                            return Date.from(dateTime.atZone(SYSTEM_ZONE).toInstant());
                        } else if (s.charAt(10) == 'T') {
                            return parseWithFormatter(s, "yyyy-MM-dd'T'HH:mm:ss");
                        }
                    }
                    break;
                case 23:
                    if (s.charAt(10) == 'T') {
                        return parseWithFormatter(s, "yyyy-MM-dd'T'HH:mm:ss.SSS");
                    } else if (s.charAt(19) == ',' || s.charAt(19) == '.') {
                        return parseWithFormatter(s, "yyyy-MM-dd HH:mm:ss.SSS");
                    }
                    break;
                case 29:
                    if (s.charAt(19) == '.') {
                        // 9 位纳秒截断为 3 位毫秒
                        return parseWithFormatter(s.substring(0, 23), "yyyy-MM-dd HH:mm:ss.SSS");
                    }
                    break;
                case 10:
                    if (b) {
                        LocalDate date = LocalDate.of(digits(s, 0, 4), digits(s, 5, 7), digits(s, 8, 10));
                        return Date.from(date.atStartOfDay(SYSTEM_ZONE).toInstant());
                    }
                    break;
                case 14:
                case 8:
                    if (isNumeric(s)) {
                        return parseWithFormatter(s, len == 14 ? "yyyyMMddHHmmss" : "yyyyMMdd");
                    }
                    break;
                default:
                    break;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Date parseSpecial(String s, int len) {
        // 紧凑带偏移量：20231025143045123+0800
        if (len == 22 && (s.charAt(17) == '+' || s.charAt(17) == '-') && isNumeric(s.substring(0, 17))) {
            try {
                String offsetText = s.substring(17);
                ZoneOffset offset = ZoneOffset.of(offsetText.length() == 5
                        ? offsetText.substring(0, 3) + ":" + offsetText.substring(3) : offsetText);
                OffsetDateTime dateTime = OffsetDateTime.of(
                        digits(s, 0, 4), digits(s, 4, 6), digits(s, 6, 8),
                        digits(s, 8, 10), digits(s, 10, 12), digits(s, 12, 14),
                        digits(s, 14, 17) * 1_000_000, offset);
                return Date.from(dateTime.toInstant());
            } catch (Exception ignored) {
            }
        }
        // 中文时间：14时30分45秒
        if (s.indexOf('时') > 0 || s.indexOf('分') > 0) {
            try {
                String[] parts = s.split("[时分秒]");
                if (parts.length >= 3) {
                    LocalTime time = LocalTime.of(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[2].trim()));
                    return Date.from(LocalDateTime.of(LocalDate.now(), time).atZone(SYSTEM_ZONE).toInstant());
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static Date parseSmart(String s) {
        String normalized = truncateFraction(s);
        if (normalized.indexOf('T') > 0) {
            try {
                if (normalized.endsWith("Z") && normalized.contains("+")) {
                    return Date.from(OffsetDateTime.parse(normalized.substring(0, normalized.length() - 1)).toInstant());
                }
                if (normalized.indexOf('Z') > 0) {
                    return Date.from(Instant.parse(normalized));
                }
                if (normalized.indexOf('+') > 0 || normalized.indexOf('-') > 0) {
                    return Date.from(OffsetDateTime.parse(normalized).toInstant());
                }
            } catch (Exception ignored) {
            }
        }
        if (normalized.indexOf(':') > 0) {
            Date time = parseTime(normalized);
            if (time != null) {
                return time;
            }
        }
        if (normalized.indexOf('-') > 0 || normalized.indexOf('/') > 0 || normalized.indexOf('.') > 0) {
            return parseVariableDate(normalized);
        }
        return null;
    }

    /**
     * 小数秒截断为 3 位毫秒：{@code 2026-03-25 11:00:00.152636324} → {@code 2026-03-25 11:00:00.152}
     */
    private static String truncateFraction(String s) {
        int dotIndex = s.indexOf('.');
        if (dotIndex < 0) {
            return s;
        }
        int end = dotIndex + 1;
        while (end < s.length() && Character.isDigit(s.charAt(end))) {
            end++;
        }
        if (end - dotIndex - 1 <= 3) {
            return s;
        }
        return s.substring(0, dotIndex + 4) + s.substring(end);
    }

    private static Date parseTime(String s) {
        try {
            if (s.contains("+") || s.contains("-")) {
                try {
                    return Date.from(OffsetDateTime.parse(LocalDate.now() + "T" + s).toInstant());
                } catch (Exception e) {
                    LocalTime time = LocalTime.parse(s, formatter("HH:mm:ss.SSS+HH:mm"));
                    return Date.from(LocalDateTime.of(LocalDate.now(), time).atZone(SYSTEM_ZONE).toInstant());
                }
            }
            LocalTime time = LocalTime.parse(s, formatter(s.contains(".") ? "HH:mm:ss.SSS" : "HH:mm:ss"));
            return Date.from(LocalDateTime.of(LocalDate.of(1970, 1, 1), time).atZone(SYSTEM_ZONE).toInstant());
        } catch (Exception e) {
            return null;
        }
    }

    private static Date parseVariableDate(String s) {
        try {
            String[] parts = s.replace('/', '-').replace('.', '-').split(" ", 2);
            String[] dateParts = parts[0].split("-");
            if (dateParts.length != 3) {
                return null;
            }
            int year = Integer.parseInt(dateParts[0]);
            int month = Integer.parseInt(dateParts[1]);
            int day = Integer.parseInt(dateParts[2]);
            if (month < 1 || month > 12 || day < 1 || day > 31) {
                return null;
            }
            StringBuilder std = new StringBuilder()
                    .append(year).append('-')
                    .append(String.format("%02d", month)).append('-')
                    .append(String.format("%02d", day));
            if (parts.length > 1) {
                String[] timeParts = parts[1].split(":");
                int hour = Integer.parseInt(timeParts[0]);
                int minute = timeParts.length > 1 ? Integer.parseInt(timeParts[1]) : 0;
                int second = timeParts.length > 2 ? Integer.parseInt(timeParts[2]) : 0;
                if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
                    return null;
                }
                std.append(' ').append(String.format("%02d", hour))
                        .append(':').append(String.format("%02d", minute))
                        .append(':').append(String.format("%02d", second));
            }
            return parseByFormatters(std.toString(), std.length());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Date parseByFormatters(String s, int len) {
        for (DateTimeFormatter fmt : COMMON_FORMATTERS) {
            Date result = parseWithFormatter(s, fmt);
            if (result != null) {
                return result;
            }
        }
        List<DateTimeFormatter> bucket = LENGTH_BUCKETS.get(len);
        if (bucket != null) {
            for (DateTimeFormatter fmt : bucket) {
                Date result = parseWithFormatter(s, fmt);
                if (result != null) {
                    return result;
                }
            }
        }
        for (DateTimeFormatter fmt : VARIABLE_FORMATTERS) {
            Date result = parseWithFormatter(s, fmt);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private static Date parseWithFormatter(String s, String pattern) {
        return parseWithFormatter(s, formatter(pattern));
    }

    private static Date parseWithFormatter(String s, DateTimeFormatter fmt) {
        try {
            TemporalAccessor accessor = fmt.parse(s);
            if (accessor.isSupported(ChronoField.OFFSET_SECONDS) || accessor.isSupported(ChronoField.INSTANT_SECONDS)) {
                return Date.from(Instant.from(accessor));
            }
            if (accessor.isSupported(ChronoField.YEAR) && accessor.isSupported(ChronoField.HOUR_OF_DAY)) {
                return Date.from(LocalDateTime.from(accessor).atZone(SYSTEM_ZONE).toInstant());
            }
            if (accessor.isSupported(ChronoField.DAY_OF_MONTH)) {
                return Date.from(LocalDate.from(accessor).atStartOfDay(SYSTEM_ZONE).toInstant());
            }
            if (accessor.isSupported(ChronoField.HOUR_OF_DAY)) {
                return Date.from(LocalDate.of(1970, 1, 1).atTime(LocalTime.from(accessor)).atZone(SYSTEM_ZONE).toInstant());
            }
            return Date.from(Instant.from(accessor));
        } catch (Exception e) {
            return null;
        }
    }

    private static Date parseTimestamp(String s) throws ParseException {
        try {
            long ts = Long.parseLong(s);
            // 10 位及以下视为秒，更长视为毫秒
            return new Date(s.length() <= 10 ? ts * 1000 : ts);
        } catch (NumberFormatException e) {
            throw new ParseException("Invalid timestamp: " + s, 0);
        }
    }

    private static int digits(String s, int start, int end) {
        int result = 0;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException("Invalid digit: " + c);
            }
            result = result * 10 + (c - '0');
        }
        return result;
    }

    private static boolean isNumeric(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static DateTimeFormatter formatter(String pattern) {
        return FORMATTER_CACHE.computeIfAbsent(pattern, p -> DateTimeFormatter.ofPattern(p).withZone(SYSTEM_ZONE));
    }
}