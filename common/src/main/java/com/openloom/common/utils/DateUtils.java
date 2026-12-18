package com.openloom.common.utils;

import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Calendar;
import java.util.Date;

/**
 * 日期工具类
 */
public class DateUtils {
    public static final String YYYY = "yyyy";
    public static final String YYYYMM = "yyyyMM";
    public static final String YYYY_MM = "yyyy-MM";
    public static final String YYYYMMDD = "yyyyMMdd";
    public static final String YYYY_MM_DD = "yyyy-MM-dd";
    public static final String YYYYMMDDHHMMSS = "yyyyMMddHHmmss";
    public static final String YYYY_MM_DD_HH_MM_SS = "yyyy-MM-dd HH:mm:ss";

    @NonNull
    public static Date now() {
        return new Date();
    }

    public static long nowTimestamp() {
        return now().getTime();
    }

    /**
     * 当前日期/时间的字符串值
     *
     * @return yyyyMMdd格式
     */
    @NonNull
    public static String nowString() {
        return format(YYYYMMDD, now());
    }

    /**
     * 获取指定格式的当前时间字符串
     *
     * @param format 日期/时间格式
     * @return 日期/时间字符串
     */
    @NonNull
    public static String nowString(@NonNull final String format) {
        return format(format, now());
    }

    /**
     * 将指定日期/时间格式化成指定格式
     *
     * @param format 格式
     * @param date   日期/时间
     * @return 格式化后的日期/时间
     */
    @NonNull
    public static String format(@NonNull final String format, @NonNull final Date date) {
        return new SimpleDateFormat(format).format(date);
    }

    /**
     * 将字符串转为日期/时间格式（自动判断格式）
     *
     * @param str 待转换的字符串
     * @return 日期/时间
     */
    @Nullable
    public static Date parseDate(@NonNull final String str) {
        if (StringUtils.isEmpty(str))
            return null;
        try {
            return LenientDateParser.parse(str);
        } catch (ParseException e) {
            return null;
        }
    }

    /**
     * 日期按天增减
     *
     * @param date 日期
     * @param days 增减的天数
     * @return 增减后的日期
     */
    @NonNull
    public static Date addDays(@NonNull Date date, int days) {
        var calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.add(Calendar.DATE, days);
        return calendar.getTime();
    }

    /**
     * 日期/时间按分钟增减
     *
     * @param date    日期/时间
     * @param minutes 增减的分钟数
     * @return 增减后的日期/时间
     */
    @NonNull
    public static Date addMinutes(@NonNull Date date, int minutes) {
        var calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.add(Calendar.MINUTE, minutes);
        return calendar.getTime();
    }

    /**
     * 在给定日期上增加指定秒数并返回新日期。
     *
     * @param date    要增加秒数的原始日期。
     * @param seconds 要增加的秒数，可为负数表示减少秒数。
     * @return 增加秒数后的新日期。
     */
    @NonNull
    public static Date addSeconds(@NonNull Date date, int seconds) {
        var calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.add(Calendar.SECOND, seconds);
        return calendar.getTime();
    }

    @NonNull
    public static Date addMilliseconds(@NonNull Date date, int milliseconds) {
        var calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.add(Calendar.MILLISECOND, milliseconds);
        return calendar.getTime();
    }

    /**
     * 在给定日期上增加指定小时数并返回新日期。
     *
     * @param date  要增加小时数的原始日期。
     * @param hours 要增加的小时数，可为负数表示减少小时数。
     * @return 增加小时数后的新日期。
     */
    @NonNull
    public static Date addHours(@NonNull Date date, int hours) {
        var calendar = Calendar.getInstance();
        calendar.setTime(date);
        calendar.add(Calendar.HOUR, hours);
        return calendar.getTime();
    }

    /**
     * 计算两个日期之间的间隔（按秒计）
     *
     * @param d1 日期1
     * @param d2 日期2
     * @return 时间间隔（秒）
     */
    public static long diffBySecond(@NonNull Date d1, @NonNull Date d2) {
        return (d2.getTime() - d1.getTime()) / 1_000;
    }

    /**
     * Date转LocalDateTime
     *
     * @param date 日期
     * @return LocalDateTime
     */
    @Nullable
    public static LocalDateTime toLocalDateTime(@Nullable Date date) {
        if (date == null) {
            return null;
        }
        return date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    /**
     * 判断指定日期是否大于当前日期
     *
     * @param date 指定的日期
     * @return 判断结果
     */
    @Contract(value = "null -> false", pure = true)
    public static boolean greaterThanNow(@Nullable Date date) {
        if (date == null) {
            return false;
        }
        return date.getTime() > now().getTime();
    }

    @NonNull
    public static String datePath() {
        return format("yyyy-MM-dd", new Date());
    }
}
