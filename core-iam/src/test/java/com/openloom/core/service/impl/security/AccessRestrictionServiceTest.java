package com.openloom.core.service.impl.security;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.security.PolicyType;
import com.openloom.core.domain.security.SysArEntity;
import com.openloom.core.event.AREvent;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 访问限制规则行为级验证：时间窗按 now 实时判定（未生效/已过期规则跳过），
 * 快照整表替换，refresh 发布广播事件通知其他节点。
 */
class AccessRestrictionServiceTest {

    private static final long IP = (10L << 24) | (1L << 16) | 2L;

    private static AccessRestrictionService.AR rule(long startIp, long endIp, Long startTime, Long endTime, boolean accept) {
        var ar = new AccessRestrictionService.AR();
        ar.id = 1L;
        ar.startIp = startIp;
        ar.endIp = endIp;
        ar.startTime = startTime;
        ar.endTime = endTime;
        ar.isAccept = accept;
        return ar;
    }

    @Test
    void futureRuleIsIgnored() {
        var service = newService();
        long future = System.currentTimeMillis() + 60_000L;
        assertTrue(service.checkIp(IP, List.of(rule(0L, Long.MAX_VALUE, future, null, false))));
    }

    @Test
    void expiredRuleIsIgnored() {
        var service = newService();
        long past = System.currentTimeMillis() - 60_000L;
        assertTrue(service.checkIp(IP, List.of(rule(0L, Long.MAX_VALUE, null, past, false))));
    }

    @Test
    void activeDenyRuleRejects() {
        var service = newService();
        long now = System.currentTimeMillis();
        assertFalse(service.checkIp(IP, List.of(rule(0L, Long.MAX_VALUE, now - 1000L, now + 60_000L, false))));
    }

    @Test
    void activeAcceptRuleAllows() {
        var service = newService();
        long now = System.currentTimeMillis();
        assertTrue(service.checkIp(IP, List.of(rule(0L, Long.MAX_VALUE, now - 1000L, now + 60_000L, true))));
    }

    @Test
    void loadArListReplacesSnapshot() {
        var service = newService();
        var entity = new SysArEntity();
        entity.setId(5L);
        entity.setStartIp("10.0.0.1");
        entity.setEndIp("10.0.0.9");
        entity.setType(PolicyType.DENY);
        service.rows = List.of(entity);
        service.loadArList();
        assertEquals(1, service.getCacheList().size());
        assertEquals(5L, service.getCacheList().getFirst().getId());
        service.rows = List.of();
        service.loadArList();
        assertTrue(service.getCacheList().isEmpty());
    }

    @Test
    void refreshBroadcastsEvent() {
        var service = newService();
        var published = new AtomicReference<Object>();
        service.setEventBusEvents(published);
        service.refresh();
        assertInstanceOf(AREvent.class, published.get());
        assertEquals(BusinessType.OTHER, ((AREvent) published.get()).type());
    }

    private static TestService newService() {
        //BaseService 构造器依赖 Solon 容器，单测绕过构造器分配并补齐初始状态
        var service = UnsafeAllocator.allocate(TestService.class);
        service.rows = new ArrayList<>();
        service.arList = List.of();
        return service;
    }

    private static final class TestService extends AccessRestrictionService {
        private List<SysArEntity> rows = new ArrayList<>();

        @Override
        protected List<SysArEntity> getAvailableList() {
            return rows;
        }

        private void setEventBusEvents(AtomicReference<Object> published) {
            this.eventBusService = (IEventBusService) Proxy.newProxyInstance(
                    AccessRestrictionServiceTest.class.getClassLoader(), new Class<?>[]{IEventBusService.class},
                    (p, method, args) -> {
                        if ("publishAsync".equals(method.getName()) && args != null && args.length > 0) {
                            published.set(args[0]);
                        }
                        return null;
                    });
        }
    }
}
