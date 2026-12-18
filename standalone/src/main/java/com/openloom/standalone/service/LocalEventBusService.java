package com.openloom.standalone.service;

import com.openloom.common.handle.VoidEventEntityHandler;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.event.Message;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.event.LocalEventEntitySupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

@XSlf4j
@Component
public class LocalEventBusService implements IEventBusService {
    //以consumer实例本身为去重键，避免以topic+类名拼接作键时lambda场景下多个订阅者被误判为同一个
    protected final Map<Object, SubscriptionInfo> listeners = new ConcurrentHashMap<>();

    protected static class SubscriptionInfo {
        protected final String topic;
        protected final VoidEventEntityHandler<?> listener;

        protected SubscriptionInfo(String topic, VoidEventEntityHandler<?> listener) {
            this.topic = topic;
            this.listener = listener;
        }
    }

    @Override
    public void publish(Object data) {
        LocalEventEntitySupport.publish(data);
    }

    @Override
    public void publish(String topic, Object data) {
        LocalEventEntitySupport.publish(topic, data);
    }

    @Override
    public void publishAsync(Object data) {
        LocalEventEntitySupport.publishAsync(data);
    }

    @Override
    public void publishAsync(String topic, Object data) {
        LocalEventEntitySupport.publishAsync(topic, data);
    }

    @Override
    public <T> void subscribe(Class<T> clazz, Consumer<Message<T>> consumer) {
        AssertUtils.notNull(clazz, "订阅的类不能为空");
        subscribe(clazz.getName(), clazz, consumer);
    }

    @Override
    public <T> void subscribe(String topic, Class<T> clazz, Consumer<Message<T>> consumer) {
        AssertUtils.notEmpty(topic, "订阅的topic不能为空");
        AssertUtils.notNull(clazz, "订阅的类不能为空");
        AssertUtils.notNull(consumer, "订阅的消费者不能为空");
        //putIfAbsent保证判重与注册为原子操作，仅首次注册时才调用底层subscribe
        var existing = listeners.putIfAbsent(consumer, new SubscriptionInfo(topic, null));
        if (existing == null) {
            VoidEventEntityHandler<T> listener = t -> consumer.accept(new Message<>(t, null, IdUtils.getWorkerId()));
            listeners.put(consumer, new SubscriptionInfo(topic, listener));
            LocalEventEntitySupport.subscribe(topic, clazz, listener);
        }
    }

    @Override
    public <T> void subscribePattern(String topicPattern, Class<T> clazz, Consumer<Message<T>> consumer) {
        //单机模式无跨节点发布，主题模式等价于订阅该主题本身
        subscribe(topicPattern, clazz, consumer);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> void unsubscribe(String topic, Consumer<Message<T>> consumer) {
        AssertUtils.notEmpty(topic, "订阅的topic不能为空");
        AssertUtils.notNull(consumer, "订阅的消费者不能为空");
        var info = listeners.remove(consumer);
        if (info != null && info.listener != null && topic.equals(info.topic)) {
            LocalEventEntitySupport.unsubscribe(topic, (VoidEventEntityHandler<T>) info.listener);
        }
    }
}
