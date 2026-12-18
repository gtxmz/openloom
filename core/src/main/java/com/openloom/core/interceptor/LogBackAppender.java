package com.openloom.core.interceptor;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.rolling.RollingFileAppender;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.event.LogEvent;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.log.LogService;
import com.openloom.core.utils.ClusterUtils;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 主要用于通过事件总线发布日志，便于在不登录服务器的情况下查看实时的日志
 */
public class LogBackAppender<E> extends RollingFileAppender<E> {
    private static IEventBusService eventBusService;
    private static final AtomicBoolean publish = new AtomicBoolean(false);
    private static final AtomicLong timestamp = new AtomicLong(System.currentTimeMillis());

    static {
        BeanUtils.getBeanAsync(IEventBusService.class, bean -> {
            eventBusService = bean;
            eventBusService.subscribe(LogEvent.class, event -> {
                if (event == null) {
                    return;
                }
                var e = event.data();
                if (e != null) {
                    //只响应发往本节点或全局的开关事件，避免其它节点的超时关闭影响本节点
                    if (e.nodeId() != null && e.nodeId() != IdUtils.getWorkerId()) {
                        return;
                    }
                    if (e.publish()) {
                        startPublish();
                    } else {
                        stopPublish();
                    }
                }
            });
        });
    }

    @Override
    protected void subAppend(E e) {
        if (publish.get() && timestamp.get() < System.currentTimeMillis() && eventBusService != null) {
            //本节点发布窗口到期：停止发布并向本节点发关闭事件（同时复位开关，避免后续每条日志重复发关闭事件）
            stopPublish();
            eventBusService.publishAsync(new LogEvent(false, IdUtils.getWorkerId()));
            super.subAppend(e);
            return;
        }
        if (publish.get() && eventBusService != null && e instanceof ILoggingEvent event) {
            //集群模式按节点主题发布（任一节点可订阅全部节点），单机模式直接发布前缀主题
            var topic = ClusterUtils.isClusterMode()
                    ? LogService.SYS_LOG_STREAM_TOPIC + ":" + IdUtils.getWorkerId()
                    : LogService.SYS_LOG_STREAM_TOPIC;
            eventBusService.publishAsync(topic, event);
        }
        super.subAppend(e);
    }

    /**
     * 开始发布日志，10秒后停止，需要定期调用本函数才能持续发布日志
     */
    protected static void startPublish() {
        publish.set(true);
        timestamp.set(System.currentTimeMillis() + 10 * 1000);
    }

    /**
     * 停止发布日志
     */
    protected static void stopPublish() {
        publish.set(false);
    }
}
