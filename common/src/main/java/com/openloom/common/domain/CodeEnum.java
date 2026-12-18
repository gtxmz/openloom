package com.openloom.common.domain;

public interface CodeEnum<T extends Number> {
    /**
     * 获取枚举对应的数字编码
     */
    T getCode();
}
