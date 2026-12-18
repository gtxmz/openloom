package com.openloom.common.lambda;

import java.io.Serializable;

@FunctionalInterface
public interface Property<T, R> extends Serializable {
    R apply(T var1);
}