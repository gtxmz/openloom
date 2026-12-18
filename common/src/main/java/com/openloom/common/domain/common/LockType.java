package com.openloom.common.domain.common;

public enum LockType {
    NORMAL,//普通锁（可重入锁）
    FAIR,//公平锁
    READ,//读写锁中的读锁
    WRITE,//读写锁中的写锁
}
