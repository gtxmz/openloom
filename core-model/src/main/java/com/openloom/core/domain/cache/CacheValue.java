package com.openloom.core.domain.cache;

public class CacheValue<T> {
    public String key;
    public T value;
    public Long ttl;
}
