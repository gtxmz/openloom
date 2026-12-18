package com.openloom.common.json;

import tools.jackson.core.type.TypeReference;

import java.lang.reflect.Type;

/**
 * 以反射 {@link Type} 构造的类型引用，用于泛型反序列化。
 *
 * @param <T> 目标类型
 */
public class OpenloomTypeReference<T> extends TypeReference<T> {
    private final Type type;

    /**
     * 构建类型引用。
     *
     * @param type 目标类型
     */
    public OpenloomTypeReference(Type type) {
        this.type = type;
    }

    @Override
    public Type getType() {
        return type;
    }
}