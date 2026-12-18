package com.openloom.core.interceptor;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.filter.Filter;
import ch.qos.logback.core.spi.FilterReply;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.common.utils.IdUtils;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.slf4j.MDC;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 动态调整日志级别
 * 原理：通过事件总线监听配置的变化，及时更新过滤级别，然后本过滤器再根据配置的级别进行过滤
 */
@XSlf4j
public class LogBackFilter extends Filter<ILoggingEvent> {
    @Getter
    private static volatile Level level = isPrdEnv() ? Level.WARN : Level.INFO;

    private static boolean isPrdEnv() {
        var cfg = Solon.cfg();
        return cfg != null && "prd".equals(cfg.getProperty(ConfigKey.SOLON_ENV));
    }
    @Getter
    //不需要打印TRACE、DEBUG级别日志的类
    private static final List<String> ignoreList = new CopyOnWriteArrayList<>(List.of(
            "org.apache.hc",
            "io.netty",
            "com.zaxxer",
            "com.clickhouse",
            "org.quartz",
            "cn.hutool.log",
            "org.eclipse.jetty"
    ));

    static {
        //订阅日志级别配置的变更事件
        BeanUtils.getBeanAsync(IEventBusService.class, bean -> {
            bean.subscribe(ConfigEvent.class, message -> {
                var e = message.data();
                if (e.key().equals(ConfigKey.LOG_LEVEL)) {
                    Level configLevel = Level.toLevel(e.value(), null);
                    if (configLevel == null) {
                        throw new ArgumentException("配置项[" + e.key() + "]的值转ch.qos.logback.classic.Level失败！");
                    }
                    level = configLevel;
                }
            });
        });
    }

    @Override
    public FilterReply decide(ILoggingEvent event) {
        if (MDC.get("TRACE_ID") == null && IdUtils.isWorkerIdAvailable()) {
            try {
                MDC.put("TRACE_ID", IdUtils.getId().toString());
            } catch (Exception ignored) {
                // 发号器未就绪/已停止时不影响日志输出
            }
        }
        if (!event.getLevel().isGreaterOrEqual(Level.INFO)) {
            //若打印日志的类在ignoreList中，且日志级别小于INFO，则拒绝打印
            for (var className : ignoreList) {
                if (event.getLoggerName().startsWith(className)) {
                    return FilterReply.DENY;
                }
            }
        }
        //与当前配置的日志级别比较，若大于等于则通过
        if (event.getLevel().isGreaterOrEqual(level)) {
            return FilterReply.NEUTRAL;
        }
        return FilterReply.DENY;
    }
}
