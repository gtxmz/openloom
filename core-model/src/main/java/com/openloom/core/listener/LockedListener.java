package com.openloom.core.listener;

public interface LockedListener<T> {
    T onLocked() throws Throwable;
}
