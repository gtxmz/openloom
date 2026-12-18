package com.openloom.core.service.impl.api;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.domain.event.Message;
import com.openloom.core.event.ApiClientEvent;
import com.openloom.core.service.event.IEventBusService;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * API 客户端本地缓存跨节点失效：收到其他节点广播的变更事件后重建（移除）本地 OkHttpClient 缓存。
 */
class ApiClientServiceEventTest {

    @Test
    void apiClientEventInvalidatesLocalClientOnOtherNode() throws Exception {
        IdUtils.setWorkerId(1);
        //BaseService 构造器依赖 Solon 容器，单测绕过构造器分配并补齐 clientMap
        var service = allocate(ApiClientService.class);
        try {
            var field = ApiClientService.class.getDeclaredField("clientMap");
            field.setAccessible(true);
            field.set(service, new ConcurrentHashMap<Long, ApiClientService.CachedClient>());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        var subscribers = new ArrayList<Consumer<Message<?>>>();
        service.eventBusService = (IEventBusService) Proxy.newProxyInstance(
                ApiClientServiceEventTest.class.getClassLoader(), new Class<?>[]{IEventBusService.class},
                (p, method, args) -> {
                    if ("subscribe".equals(method.getName()) && args != null && args.length == 2
                            && args[0] instanceof Class<?> type && type == ApiClientEvent.class) {
                        @SuppressWarnings("unchecked")
                        var consumer = (Consumer<Message<?>>) args[1];
                        subscribers.add(consumer);
                    }
                    return null;
                });
        service.init();
        assertFalse(subscribers.isEmpty());
        service.clientMap.put(5L, new ApiClientService.CachedClient(new OkHttpClient(), LocalDateTime.now(), 0L));
        service.clientMap.put(6L, new ApiClientService.CachedClient(new OkHttpClient(), LocalDateTime.now(), 0L));
        @SuppressWarnings("unchecked")
        var consumer = (Consumer<Message<ApiClientEvent>>) (Consumer<?>) subscribers.getFirst();
        //本节点广播的事件不重复处理
        consumer.accept(new Message<>(new ApiClientEvent(BusinessType.UPDATE, 5L), null, 1));
        assertTrue(service.clientMap.containsKey(5L));
        //其他节点的事件按 id 移除缓存
        consumer.accept(new Message<>(new ApiClientEvent(BusinessType.UPDATE, 5L), null, 2));
        assertFalse(service.clientMap.containsKey(5L));
        //批量删除事件按 ids 移除缓存
        consumer.accept(new Message<>(new ApiClientEvent(BusinessType.DELETE, List.of(6L)), null, 2));
        assertFalse(service.clientMap.containsKey(6L));
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        var unsafeType = Class.forName("sun.misc.Unsafe");
        var theUnsafe = unsafeType.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        var unsafe = theUnsafe.get(null);
        var allocate = unsafeType.getMethod("allocateInstance", Class.class);
        return type.cast(allocate.invoke(unsafe, type));
    }
}
