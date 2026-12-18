package com.openloom.common.handle;

public interface VoidEventEntityHandler<T> {
    //回调
    void handle(T t);

    //所有监听器回调成功，可以在此提交事务
    default void onSuccess(T t) {
    }

    //有监听器回调失败，可以在此回滚事务
    default void onFailed(T t, Throwable e) {
    }
}
