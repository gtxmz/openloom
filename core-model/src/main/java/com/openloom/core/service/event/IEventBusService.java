package com.openloom.core.service.event;


import com.openloom.core.domain.event.Message;

import java.util.function.Consumer;
/**
 * 事件服务服务接口，支持集群模式
 */
public interface IEventBusService {
    //默认的超时时间（秒），集群模式下处理订阅消息时应确保不能超时，否则发布者会收到超时的异常
    int DEFAULT_TIMEOUT = 30;

    void publish(Object data);

    void publish(String topic, Object data);

    void publishAsync(Object data);

    void publishAsync(String topic, Object data);

    <T> void subscribe(Class<T> clazz, Consumer<Message<T>> consumer);

    <T> void subscribe(String topic, Class<T> clazz, Consumer<Message<T>> consumer);

    /**
     * 按主题模式订阅，仅集群模式下能收到其他节点发布的消息；单机模式下等价于订阅精确主题
     */
    <T> void subscribePattern(String topicPattern, Class<T> clazz, Consumer<Message<T>> consumer);

    <T> void unsubscribe(String topic, Consumer<Message<T>> consumer);
}
