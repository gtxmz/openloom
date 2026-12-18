package com.openloom.core.utils;

import com.cronutils.model.Cron;
import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinition;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.model.time.ExecutionTime;
import com.cronutils.parser.CronParser;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * cron表达式相关工具类
 */
@XSlf4j
public class CronUtils {
    /**
     * 检查cron表达式的合法性
     *
     * @param cronStr cron表达式
     * @return 是否合法
     */
    @Contract(value = "null -> false", pure = true)
    public static boolean isValid(@Nullable String cronStr) {
        if (StringUtils.isEmpty(cronStr)) {
            return false;
        }
        try {
            CronDefinition cronDefinition = CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ);
            CronParser parser = new CronParser(cronDefinition);
            parser.parse(cronStr);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return true;
    }

    /**
     * 根据cron表达式解析最近几次的执行时间（格式化为字符串）
     *
     * @param cronStr cron表达式
     * @param num     次数
     * @return 时间列表
     */
    @NonNull
    public static List<String> getExecutionTimeStr(@NonNull String cronStr, int num) {
        return getExecutionTimeStr(cronStr, num, null);
    }

    /**
     * 根据cron表达式解析最近几次的执行时间（格式化为字符串），按指定时区计算
     *
     * @param cronStr cron表达式
     * @param num     次数
     * @param zone    时区，为空取系统默认
     * @return 时间列表
     */
    @NonNull
    public static List<String> getExecutionTimeStr(@NonNull String cronStr, int num, @Nullable String zone) {
        var timeList = getExecutionTime(cronStr, num, zone);
        DateTimeFormatter format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        List<String> resultList = new ArrayList<>(num);
        for (ZonedDateTime item : timeList) {
            if (item != null) {
                resultList.add(item.format(format));
            }
        }
        return resultList;
    }

    /**
     * 根据cron表达式解析最近几次的执行时间
     *
     * @param cronStr cron表达式
     * @param num     次数
     * @return 时间列表
     */
    @NonNull
    public static List<ZonedDateTime> getExecutionTime(@NonNull String cronStr, int num) {
        return getExecutionTime(cronStr, num, null);
    }

    /**
     * 根据cron表达式解析最近几次的执行时间，按指定时区计算
     *
     * @param cronStr cron表达式
     * @param num     次数
     * @param zone    时区，为空取系统默认
     * @return 时间列表
     */
    @NonNull
    public static List<ZonedDateTime> getExecutionTime(@NonNull String cronStr, int num, @Nullable String zone) {
        CronParser parser = new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ));
        Cron cron = parser.parse(cronStr);
        ExecutionTime time = ExecutionTime.forCron(cron);
        var zoneId = StringUtils.isEmpty(zone) ? ZoneId.systemDefault() : ZoneId.of(zone);
        ZonedDateTime now = ZonedDateTime.now(zoneId);
        ZonedDateTime next = getNext(time, now);
        List<ZonedDateTime> timeList = new ArrayList<>(num);
        if (next != null) {
            timeList.add(next);
        }
        for (int i = 1; i < num; i++) {
            if (next == null) {
                break;
            }
            next = getNext(time, next);
            if (next != null) {
                timeList.add(next);
            }
        }
        return timeList;
    }

    @Nullable
    private static ZonedDateTime getNext(@NonNull ExecutionTime time, @Nullable ZonedDateTime current) {
        return time.nextExecution(current).orElse(null);
    }

    /**
     * 反解 cron 最近一次（含当前时刻）的执行时间，用于确定本次触发对应的计划时刻
     *
     * @param cronStr cron表达式（Quartz 定义）
     * @param zone    时区，为空取系统默认
     * @return 最近一次执行时间（秒级，纳秒清零）；无法解析返回空
     */
    @Nullable
    public static LocalDateTime getLastExecutionTime(@NonNull String cronStr, @Nullable String zone) {
        return getLastExecutionTime(cronStr, zone, System.currentTimeMillis());
    }

    /**
     * 按指定毫秒时刻反解 cron 最近一次（含当前时刻）的执行时间，供集群统一时钟使用
     *
     * @param cronStr   cron表达式（Quartz 定义）
     * @param zone      时区，为空取系统默认
     * @param nowMillis 参考时刻（毫秒时间戳）
     * @return 最近一次执行时间（秒级，纳秒清零）；无法解析返回空
     */
    @Nullable
    public static LocalDateTime getLastExecutionTime(@NonNull String cronStr, @Nullable String zone, long nowMillis) {
        if (!isValid(cronStr)) {
            return null;
        }
        var parser = new CronParser(CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ));
        var time = ExecutionTime.forCron(parser.parse(cronStr));
        var zoneId = StringUtils.isEmpty(zone) ? ZoneId.systemDefault() : ZoneId.of(zone);
        var now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId);
        return time.lastExecution(now).map(t -> t.toLocalDateTime().withNano(0)).orElse(null);
    }
}
