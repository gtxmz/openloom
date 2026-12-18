package com.openloom.common.handle;

import com.openloom.common.domain.EventEntity;

public interface EventEntityHandler<T extends EventEntity<R>, R> {
    //回调
    R handle(T t);

    //所有监听器回调成功，可以在此提交事务
    default void onSuccess(T t) {
    }

    //有监听器回调失败，可以在此回滚事务
    default void onFailed(T t, Throwable e) {
    }
}
