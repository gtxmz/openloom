package com.openloom.cluster.service;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.*;
import com.openloom.core.domain.event.Message;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.redisson.Redisson;
import org.redisson.api.RCountDownLatch;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;
import org.redisson.api.listener.PatternMessageListener;
import org.redisson.client.protocol.RedisCommands;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * 分布式事件总线
 */
@XSlf4j
@Component
public class DistributedEventBusService implements IEventBusService {
    @Inject
    private ICacheService cacheService;
    @Inject
    private RedissonClient client;
    private final String ERR_MSG_KEY = ":errMsg";
    private final ConcurrentMap<String, MessageListener<?>> listeners = new ConcurrentHashMap<>();
    private final ConcurrentMap<MessageListener<?>, List<Consumer<?>>> consumers = new ConcurrentHashMap<>();
    /**
     * 模式订阅的监听器ID：Redisson 的 RPatternTopic 只能按ID注销
     */
    private final ConcurrentMap<String, Integer> patternListenerIds = new ConcurrentHashMap<>();

    @Override
    public void publish(Object data) {
        publish(data.getClass().getName(), data);
    }

    @Override
    public void publish(String topic, Object data) {
        AssertUtils.notEmpty(topic, "发布的主题不能为空");
        AssertUtils.notNull(data, "发布的数据不能为空");
        var count = getNumSub(topic);
        if (count == null || count <= 0) {
            //没有订阅者的主题直接返回，避免无意义的 Redis 往返与等待
            log.debug("主题[{}]无订阅者，跳过发布", topic);
            return;
        }
        String latchKey = "sys_pubsub:latch:" + IdUtils.getSimpleUUID();
        RCountDownLatch latch = client.getCountDownLatch(latchKey);
        log.debug("设置计数器，key:{},count:{}", latchKey, count);
        latch.trySetCount(count);
        client.getTopic(topic).publishAsync(createMessage(data, latchKey));
        long timeoutSeconds = Solon.cfg().getLong(ConfigKey.CLUSTER_EVENT_TIMEOUT_SECONDS, 5L);
        try {
            log.debug("等待处理消息，key:{}", latchKey);
            boolean allProcessed = latch.await(timeoutSeconds, TimeUnit.SECONDS);
            log.debug("读取错误消息，key:{}", latchKey + ERR_MSG_KEY);
            String errMsg = cacheService.getString(latchKey + ERR_MSG_KEY);
            cacheService.remove(latchKey + ERR_MSG_KEY);
            if (allProcessed) {
                log.debug("消息主题[{}]全部处理完成", topic);
                if (errMsg != null) {
                    //订阅者的局部失败只记录不阻断发布方业务
                    log.error("消息主题[{}]的订阅者中有抛出异常消息：{}", topic, errMsg);
                }
            } else {
                log.error("发布消息等待响应超时，topic:{},data:{}", topic, JsonUtils.serialize(data));
            }
        } catch (Exception e) {
            log.error("==> 等待处理消息出错，topic:{}", topic, e);
        } finally {
            try {
                latch.delete();
            } catch (Exception e) {
                log.debug("删除计数器失败：{}", e.getMessage());
            }
        }
    }

    @Override
    public void publishAsync(Object data) {
        publishAsync(data.getClass().getName(), data);
    }

    @Override
    public void publishAsync(String topic, Object data) {
        AssertUtils.notEmpty(topic, "发布的主题不能为空");
        AssertUtils.notNull(data, "发布的数据不能为空");
        client.getTopic(topic).publishAsync(createMessage(data, null));
    }

    @Override
    public <T> void subscribe(Class<T> clazz, Consumer<Message<T>> consumer) {
        subscribe(clazz.getName(), clazz, consumer);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> void subscribe(String topic, Class<T> clazz, Consumer<Message<T>> consumer) {
        AssertUtils.notEmpty(topic, "订阅的主题不能为空");
        AssertUtils.notNull(clazz, "订阅的类不能为空");
        AssertUtils.notNull(consumer, "订阅的消费者不能为空");
        var listener = (MessageListener<Message<T>>) listeners.get(topic);
        if (listener == null) {
            listener = (_, msg) -> dispatch(topic, msg);
            listeners.put(topic, listener);
            List<Consumer<?>> consumerList = new ArrayList<>();
            consumers.put(listener, consumerList);
            consumerList.add(consumer);
            client.getTopic(topic).addListener(Message.class, listener);
        } else {
            consumers.get(listener).add(consumer);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> void subscribePattern(String topicPattern, Class<T> clazz, Consumer<Message<T>> consumer) {
        AssertUtils.notEmpty(topicPattern, "订阅的主题模式不能为空");
        AssertUtils.notNull(clazz, "订阅的类不能为空");
        AssertUtils.notNull(consumer, "订阅的消费者不能为空");
        var listener = (MessageListener<Message<T>>) listeners.get(topicPattern);
        if (listener == null) {
            listener = (_, msg) -> dispatch(topicPattern, msg);
            listeners.put(topicPattern, listener);
            List<Consumer<?>> consumerList = new ArrayList<>();
            consumers.put(listener, consumerList);
            consumerList.add(consumer);
            //RPatternTopic 只接受三参 PatternMessageListener，且注销必须用 addListener 返回的ID
            PatternMessageListener<Message> patternListener = (_, _, msg) -> dispatch(topicPattern, (Message<T>) msg);
            var listenerId = client.getPatternTopic(topicPattern).addListener(Message.class, patternListener);
            patternListenerIds.put(topicPattern, listenerId);
        } else {
            consumers.get(listener).add(consumer);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> void dispatch(String topicKey, Message<T> msg) {
        log.debug("收到订阅消息：{}", msg);
        var listener = (MessageListener<Message<T>>) listeners.get(topicKey);
        if (listener == null) {
            return;
        }
        var list = consumers.get(listener);
        log.debug("消费者列表：{}", list);
        if (ListUtils.isNotEmpty(list)) {
            final Exception[] e = {null};
            CountDownLatch latch = new CountDownLatch(list.size());
            for (var c : list) {
                ThreadUtils.run(() -> {
                    //恢复发布方随消息携带的租户/登录上下文：监听器里的数据库访问、审计字段回填与权限判断都依赖 ThreadLocal
                    AuthSupport.restoreContext(msg.compId(), msg.tokenInfo(), msg.userInfo());
                    try {
                        ((Consumer<Message<T>>) c).accept(msg);
                    } catch (Exception exp) {
                        e[0] = exp;
                    } finally {
                        AuthSupport.clear();
                        latch.countDown();
                    }
                });
            }
            try {
                if (!latch.await(DEFAULT_TIMEOUT, TimeUnit.SECONDS)) {
                    e[0] = new BusinessException("处理订阅消息超时！");
                }
            } catch (InterruptedException ex) {
                e[0] = ex;
            }
            if (e[0] != null) {
                try {
                    log.error("==> 处理订阅消息出错", e[0]);
                    if (StringUtils.isNotEmpty(msg.latchKey())) {
                        //处理消息报错则记录错误消息到缓存中
                        cacheService.store(msg.latchKey() + ERR_MSG_KEY, e[0].getMessage() == null ? "" : e[0].getMessage(), DEFAULT_TIMEOUT + 1);
                    }
                } catch (Exception exp) {
                    log.error("==> 写入错误消息出错", exp);
                }
            }
            try {
                //不论是否报错，都要减计数，避免发布者一直等待直至超时
                if (StringUtils.isNotEmpty(msg.latchKey())) {
                    log.debug("==> 减计数，key:{}", msg.latchKey());
                    client.getCountDownLatch(msg.latchKey()).countDown();
                }
            } catch (Exception exp) {
                log.error("==> 减计数出错", exp);
            }
        }
    }

    @Override
    public <T> void unsubscribe(String topic, Consumer<Message<T>> consumer) {
        AssertUtils.notEmpty(topic, "订阅的主题不能为空");
        AssertUtils.notNull(consumer, "订阅的消费者不能为空");
        MessageListener<?> listener = listeners.get(topic);
        if (listener != null) {
            var list = consumers.get(listener);
            list.remove(consumer);
            if (list.isEmpty()) {
                listeners.remove(topic);
                consumers.remove(listener);
                if (topic.contains("*")) {
                    var listenerId = patternListenerIds.remove(topic);
                    if (listenerId != null) {
                        client.getPatternTopic(topic).removeListener(listenerId);
                    }
                } else {
                    client.getTopic(topic).removeListener(listener);
                }
            }
        }
    }

    public Long getNumSub(String topic) {
        try {
            Redisson redisson = (Redisson) client;
            List<CompletableFuture<Long>> result = redisson.getCommandExecutor().executeAllAsync(RedisCommands.PUBSUB_NUMSUB, topic);
            //Redis Cluster 下每个分片只返回连接到该分片的订阅数，需要汇总全部节点结果
            return sumNumSub(result);
        } catch (Exception e) {
            log.error("getNumSub error", e);
            throw new RuntimeException(e);
        }
    }

    /**
     * 汇总各分片订阅数：单个分片读取失败跳过，全部分片失败时抛异常
     *
     * @param result 各分片订阅数 future
     * @return 订阅总数
     */
    static long sumNumSub(List<CompletableFuture<Long>> result) {
        long total = 0;
        int okCount = 0;
        for (var future : result) {
            try {
                var count = future.get();
                if (count != null) {
                    total += count;
                    okCount++;
                }
            } catch (Exception e) {
                log.debug("读取分片订阅数失败：{}", e.getMessage());
            }
        }
        if (okCount == 0 && !result.isEmpty()) {
            throw new IllegalStateException("所有分片读取订阅数失败");
        }
        return total;
    }

    protected Message<?> createMessage(Object data, String latchKey) {
        return new Message<>(data, latchKey, IdUtils.getWorkerId(), AuthSupport.getCompId(), AuthSupport.getTokenInfo(), AuthSupport.getUserInfo());
    }
}
