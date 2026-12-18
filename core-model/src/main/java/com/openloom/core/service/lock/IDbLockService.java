package com.openloom.core.service.lock;

import java.util.function.Supplier;

/**
 * 数据库行锁服务：在当前数据库事务内通过行锁（SELECT ... FOR UPDATE）对指定锁键加独占锁，
 * 业务回调执行完成并提交/回滚事务后自动释放锁
 */
public interface IDbLockService {
    /**
     * 在事务内加数据库行锁并执行回调
     *
     * @param lockKey     原始锁键（服务内部按 @Lock 相同的租户规则拼接前缀）
     * @param businessName 业务名，用于锁等待超时提示，可为空
     * @param waitSeconds 等待超时秒数，小于或等于 0 表示一直等待
     * @param action      加锁成功后执行的业务回调
     * @param <T>         返回值类型
     * @return 业务回调返回值
     */
    <T> T execute(String lockKey, String businessName, int waitSeconds, Supplier<T> action);
}
