package com.openloom.core.utils;

import com.openloom.common.utils.StringUtils;
import org.jspecify.annotations.NonNull;

import java.time.LocalDateTime;

public class TaskUtils {
    private static final ThreadLocal<String> taskName = new ThreadLocal<>();
    private static final ThreadLocal<Long> taskLogId = new ThreadLocal<>();
    private static final ThreadLocal<String> triggerType = new ThreadLocal<>();
    private static final ThreadLocal<LocalDateTime> fireTimeOverride = new ThreadLocal<>();

    /**
     * 判断当前线程是否在定时任务环境中
     *
     * @return 是否在定时任务环境中
     */
    public static boolean isInTask() {
        return StringUtils.isNotEmpty(taskName.get());
    }

    /**
     * 设置正在执行的定时任务名称
     *
     * @param name 定时任务名称
     */
    public static void setTaskName(@NonNull String name) {
        taskName.set(name);
    }

    /**
     * 获取正在执行的定时任务名称
     *
     * @return 定时任务名称
     */
    public static String getTaskName() {
        return taskName.get();
    }

    /**
     * 设置本次执行的定时任务日志ID（供数据流运行记录关联任务日志）
     *
     * @param logId 定时任务日志ID
     */
    public static void setTaskLogId(@NonNull Long logId) {
        taskLogId.set(logId);
    }

    /**
     * 获取本次执行的定时任务日志ID
     *
     * @return 定时任务日志ID；非定时任务执行环境返回 null
     */
    public static Long getTaskLogId() {
        return taskLogId.get();
    }

    /**
     * 设置本次触发的来源标记（人工触发/人工补跑需要区别于 cron 到点）
     *
     * @param type 触发来源名称
     */
    public static void setTriggerType(@NonNull String type) {
        triggerType.set(type);
    }

    /**
     * 获取本次触发的来源标记
     *
     * @return 触发来源名称；cron 到点为 null
     */
    public static String getTriggerType() {
        return triggerType.get();
    }

    /**
     * 设置本次触发的计划时刻覆盖值（补偿派发与重试派发需沿用协调行上的原计划时刻）
     *
     * @param fireTime 计划时刻
     */
    public static void setFireTimeOverride(@NonNull LocalDateTime fireTime) {
        fireTimeOverride.set(fireTime);
    }

    /**
     * 获取本次触发的计划时刻覆盖值
     *
     * @return 计划时刻；非补偿/重试派发返回 null
     */
    public static LocalDateTime getFireTimeOverride() {
        return fireTimeOverride.get();
    }

    /**
     * 清空本地线程变量，避免内存泄露
     */
    public static void clear() {
        taskName.remove();
        taskLogId.remove();
        triggerType.remove();
        fireTimeOverride.remove();
    }
}
