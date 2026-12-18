package com.openloom.core.service.impl;

import lombok.extern.slf4j.XSlf4j;
import org.quartz.spi.ThreadPool;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 自定义Quartz线程池（使用虚拟线程）
 */
@XSlf4j
public class  QuartzVirtualThreadPool implements ThreadPool {
    private final AtomicLong id = new AtomicLong(0);
    @Override
    public boolean runInThread(Runnable runnable) {
        var id = this.id.incrementAndGet();
        Thread.ofVirtual().name("Quartz-Thread-" + id).start(runnable);
        return true;
    }

    @Override
    public int blockForAvailableThreads() {
        return 100;
    }

    @Override
    public void initialize() {
    }

    @Override
    public void shutdown(boolean waitForJobsToComplete) {
    }

    @Override
    public int getPoolSize() {
        return Integer.MAX_VALUE;
    }

    @Override
    public void setInstanceId(String schedInstId) {
    }

    @Override
    public void setInstanceName(String schedName) {
    }
}
