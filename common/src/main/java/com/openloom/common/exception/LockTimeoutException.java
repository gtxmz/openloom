package com.openloom.common.exception;

/**
 * 锁等待超时异常：等待获取锁超过时间上限（区别于锁内业务主动抛出的 {@link LockException}）
 */
public class LockTimeoutException extends LockException {
    public LockTimeoutException(String msg) {
        super(msg);
    }

    /**
     * 判断异常（含其异常链）是否为锁等待超时
     *
     * @param e 待判断的异常
     * @return 异常链中包含锁等待超时返回 true
     */
    public static boolean isCausedBy(Throwable e) {
        for (var current = e; current != null; current = current.getCause()) {
            if (current instanceof LockTimeoutException) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }
}
