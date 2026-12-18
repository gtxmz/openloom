package com.openloom.core.service.impl.event;

import com.openloom.core.utils.ContextUtils;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.domain.EventEntity;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.handle.EventEntityHandler;
import com.openloom.common.handle.VoidEventEntityHandler;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.ThreadUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.handle.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 本地实体事件工具类，用于预埋锚点，供后续业务介入，作为对EventBus的补充：
 * 1、可获取监听器的返回值（也可以没有返回值）
 * 2、支持事务提交与回滚
 * 由于是锚点，所以不会跨集群，也不会跨机器，所以不需要考虑分布式场景
 */
@XSlf4j
public class LocalEventEntitySupport {
    //带返回值的监听器列表
    private static final ConcurrentHashMap<String, List<EventEntityHandler<?, ?>>> listeners1 = new ConcurrentHashMap<>();
    //不带返回值的监听器列表
    private static final ConcurrentHashMap<String, List<VoidEventEntityHandler<?>>> listeners2 = new ConcurrentHashMap<>();

    /**
     * 发布实体事件，不返回结果，只调用监听器，若有异常会抛出最后一个
     *
     * @param obj 实体事件对象
     */
    public static <T> void publish(T obj) {
        AssertUtils.notNull(obj, "发布的实体事件对象不能为null");
        publish(obj.getClass().getName(), obj);
    }

    /**
     * 发布实体事件，不返回结果，只调用监听器，若有异常会抛出最后一个
     *
     * @param topic 主题
     * @param obj   实体事件对象
     */
    @SuppressWarnings("unchecked")
    public static <T> void publish(String topic, T obj) {
        AssertUtils.notEmpty(topic, "发布的实体事件主题不能为空");
        AssertUtils.notNull(obj, "发布的实体事件对象不能为null");
        var list = listeners2.get(topic);
        if (ListUtils.isNotEmpty(list)) {
            Throwable ex = null;
            for (var listener : list) {
                try {
                    ((VoidEventEntityHandler<T>) listener).handle(obj);
                } catch (Exception e) {
                    ex = e;
                    log.error("实体事件监听器处理实体事件时异常", e);
                }
            }
            //开启了事务则分别调用提交或者回滚函数
            for (var listener : list) {
                try {
                    if (ex == null) {
                        ((VoidEventEntityHandler<T>) listener).onSuccess(obj);
                    } else {
                        ((VoidEventEntityHandler<T>) listener).onFailed(obj, ex);
                    }
                } catch (Exception e) {
                    log.error("调用事务提交/回滚时异常", e);
                }
            }
            if (ex != null) {
                if (ex instanceof BusinessException) {
                    throw (BusinessException) ex;
                } else {
                    throw new BusinessException(ex.getMessage());
                }
            }
        } else {
            log.debug("主题[{}]无任何监听器", topic);
        }
    }

    public static <T> void publishAsync(T obj) {
        AssertUtils.notNull(obj, "发布的实体事件对象不能为null");
        publishAsync(obj.getClass().getName(), obj);
    }

    /**
     * 异步发布实体事件，不返回结果，只调用监听器，会忽略异常
     *
     * @param obj 实体事件对象
     */
    public static <T> void publishAsync(String topic, T obj) {
        AssertUtils.notEmpty(topic, "发布的实体事件主题不能为空");
        AssertUtils.notNull(obj, "发布的实体事件对象不能为null");
        Long compId = AuthSupport.getCompId();
        Context context = Context.current();
        ThreadUtils.run(() -> {
            try {
                AuthSupport.setCompId(compId);
                ContextUtils.setContext(context);
                publish(topic, obj);
            } catch (Exception e) {
                log.error("异步发布事件失败", e);
            } finally {
                AuthSupport.clear();
                ContextUtils.clearContext();
            }
        });
    }

    /**
     * 发布实体事件并返回各个监听器的返回结果组成的数组
     * 依次调用各个监听器后返回结果的集合，不会为null，返回的List的size代表了最终调用的监听器个数，可能为0
     * 调用的监听如果抛出异常，则该条数据在返回的List中是null，并同时会抛出该异常（如有多个异常则会抛出最后一个）
     *
     * @param obj 实体事件对象
     */
    public static <T extends EventEntity<R>, R> List<R> publish(T obj) {
        return publish(obj.getClass().getName(), obj);
    }

    /**
     * 发布实体事件并返回各个监听器的返回结果组成的数组
     * 依次调用各个监听器后返回结果的集合，不会为null，返回的List的size代表了最终调用的监听器个数，可能为0
     * 调用的监听如果抛出异常，则该条数据在返回的List中是null，并同时会抛出该异常（如有多个异常则会抛出最后一个）
     *
     * @param topic 主题
     * @param obj   实体事件对象
     */
    @SuppressWarnings("unchecked")
    public static <T extends EventEntity<R>, R> List<R> publish(String topic, T obj) {
        AssertUtils.notEmpty(topic, "发布的实体事件主题不能为空");
        AssertUtils.notNull(obj, "发布的实体事件对象不能为null");
        var list = listeners1.get(topic);
        if (ListUtils.isNotEmpty(list)) {
            Exception ex = null;
            for (var listener : list) {
                R result = null;
                try {
                    result = ((EventEntityHandler<T, R>) listener).handle(obj);
                } catch (Exception e) {
                    ex = e;
                    log.error("实体事件监听器处理实体事件时异常", e);
                }
                obj.getResults().add(result);
            }
            //开启了事务则分别调用提交或者回滚函数
            for (var listener : list) {
                try {
                    if (ex == null) {
                        ((EventEntityHandler<T, R>) listener).onSuccess(obj);
                    } else {
                        ((EventEntityHandler<T, R>) listener).onFailed(obj, ex);
                    }
                } catch (Exception e) {
                    ex = e;
                    log.error("调用事务提交/回滚时异常", e);
                }
            }
            if (ex != null) {
                if (ex instanceof BusinessException) {
                    throw (BusinessException) ex;
                } else {
                    throw new BusinessException(ex.getMessage());
                }
            }
            return obj.getResults();
        } else {
            log.debug("主题[{}]无任何监听器", topic);
            return new ArrayList<>();
        }
    }

    /**
     * 订阅实体事件
     *
     * @param clazz   实体事件类型
     * @param handler 监听器
     * @param <T>     实体事件类型
     * @param <R>     监听器返回类型
     */
    public static <T extends EventEntity<R>, R> void subscribeWithResult(Class<T> clazz, EventEntityHandler<T, R> handler) {
        AssertUtils.notNull(clazz, "实体事件类型不能为null");
        AssertUtils.notNull(handler, "实体事件监听器不能为null");
        subscribeWithResult(clazz.getName(), handler);
    }

    /**
     * 订阅实体事件
     *
     * @param topic   主题
     * @param handler 监听器
     * @param <T>     实体事件类型
     * @param <R>     监听器返回类型
     */
    public static <T extends EventEntity<R>, R> void subscribeWithResult(String topic, EventEntityHandler<T, R> handler) {
        AssertUtils.notEmpty(topic, "主题不能为空");
        AssertUtils.notNull(handler, "实体事件监听器不能为null");
        listeners1.computeIfAbsent(topic, _ -> new CopyOnWriteArrayList<>()).add(handler);
    }

    /**
     * 订阅实体事件
     *
     * @param clazz   实体事件类型
     * @param handler 监听器
     * @param <T>     实体事件类型
     */
    public static <T> void subscribe(Class<T> clazz, VoidEventEntityHandler<T> handler) {
        AssertUtils.notNull(clazz, "实体事件类型不能为null");
        subscribe(clazz.getName(), clazz, handler);
    }

    /**
     * 订阅实体事件
     *
     * @param topic   主题
     * @param handler 监听器
     * @param <T>     实体事件类型
     */
    public static <T> void subscribe(String topic, Class<T> clazz, VoidEventEntityHandler<T> handler) {
        AssertUtils.notEmpty(topic, "主题不能为空");
        AssertUtils.notNull(handler, "实体事件监听器不能为null");
        listeners2.computeIfAbsent(topic, _ -> new CopyOnWriteArrayList<>()).add(handler);
    }

    /**
     * 取消订阅实体事件
     *
     * @param clazz   实体事件类型
     * @param handler 监听器
     * @param <T>     实体事件类型
     * @param <R>     监听器返回类型
     */
    public static <T extends EventEntity<R>, R> void unsubscribe(Class<T> clazz, EventEntityHandler<T, R> handler) {
        AssertUtils.notNull(clazz, "实体事件类型不能为null");
        unsubscribe(clazz.getName(), handler);
    }

    /**
     * 取消订阅实体事件
     *
     * @param topic   主题
     * @param handler 监听器
     * @param <T>     实体事件类型
     * @param <R>     监听器返回类型
     */
    public static <T extends EventEntity<R>, R> void unsubscribe(String topic, EventEntityHandler<T, R> handler) {
        AssertUtils.notEmpty(topic, "主题不能为空");
        AssertUtils.notNull(handler, "实体事件监听器不能为null");
        var list = listeners1.get(topic);
        if (list != null) {
            list.remove(handler);
            if (list.isEmpty()) {
                listeners1.remove(topic);
            }
        }
    }

    /**
     * 取消订阅实体事件
     *
     * @param clazz   实体事件类型
     * @param handler 监听器
     * @param <T>     实体事件类型
     */
    public static <T> void unsubscribe(Class<T> clazz, VoidEventEntityHandler<T> handler) {
        AssertUtils.notNull(clazz, "实体事件类型不能为null");
        unsubscribe(clazz.getName(), handler);
    }

    /**
     * 取消订阅实体事件
     *
     * @param topic   主题
     * @param handler 监听器
     * @param <T>     实体事件类型
     */
    public static <T> void unsubscribe(String topic, VoidEventEntityHandler<T> handler) {
        AssertUtils.notEmpty(topic, "主题不能为空");
        AssertUtils.notNull(handler, "实体事件监听器不能为null");
        var list = listeners2.get(topic);
        if (list != null) {
            list.remove(handler);
            if (list.isEmpty()) {
                listeners2.remove(topic);
            }
        }
    }
}
