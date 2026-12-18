package com.openloom.core.service;

import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.proxy.SysUserEntityProxy;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 事务提交后发布（BaseService.afterTranCommit）的行为钉子：
 * 无事务立即执行；事务中延迟到提交回调；回滚（回调不触发）不执行；异常不外抛。
 */
class AfterTranCommitTest {

    @Test
    void executesImmediatelyWhenNotInTransaction() {
        var service = service(false);
        var count = new AtomicInteger();
        service.afterTranCommit(count::incrementAndGet);
        assertEquals(1, count.get());
        assertTrue(service.listeners.isEmpty());
    }

    @Test
    void defersUntilCommitWhenInTransaction() {
        var service = service(true);
        var count = new AtomicInteger();
        service.afterTranCommit(count::incrementAndGet);
        assertEquals(0, count.get());
        assertEquals(1, service.listeners.size());
        // 模拟事务提交回调
        service.listeners.getFirst().run();
        assertEquals(1, count.get());
    }

    @Test
    void doesNotExecuteWhenTransactionRolledBack() {
        var service = service(true);
        var count = new AtomicInteger();
        service.afterTranCommit(count::incrementAndGet);
        // 回滚时容器不会回调注册的监听器，动作保持未执行
        assertEquals(0, count.get());
        assertEquals(1, service.listeners.size());
    }

    @Test
    void swallowsFailureSoBusinessFlowContinues() {
        var service = service(false);
        // 提交后动作失败不得影响业务主流程
        service.afterTranCommit(() -> {
            throw new IllegalStateException("boom");
        });
    }

    private static ProbeService service(boolean inTransaction) {
        // Unsafe 分配不执行字段初始化器，监听列表需显式补上
        var service = UnsafeAllocator.allocate(ProbeService.class);
        service.inTransaction = inTransaction;
        service.listeners = new ArrayList<>();
        return service;
    }

    /**
     * 仅覆盖事务判定与监听注册的探针，不触碰数据库
     */
    static class ProbeService extends BaseService<SysUserEntity, SysUserEntityProxy> {
        boolean inTransaction;
        List<Runnable> listeners;

        @Override
        protected boolean inTransaction() {
            return inTransaction;
        }

        @Override
        protected void registerCommitListener(Runnable action) {
            listeners.add(action);
        }
    }
}
