package com.openloom.cluster.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 分布式事件总线分片订阅数汇总行为级验证：单个分片失败跳过求和，全部分片失败才抛异常。
 */
class DistributedEventBusServiceTest {

    @Test
    void sumsAllCompletedShards() {
        var futures = List.of(CompletableFuture.completedFuture(1L), CompletableFuture.completedFuture(2L));
        assertEquals(3L, DistributedEventBusService.sumNumSub(futures));
    }

    @Test
    void failingShardIsSkippedWhenOthersSucceed() {
        var futures = new ArrayList<CompletableFuture<Long>>();
        futures.add(CompletableFuture.failedFuture(new RuntimeException("分片读取失败")));
        futures.add(CompletableFuture.completedFuture(5L));
        assertEquals(5L, DistributedEventBusService.sumNumSub(futures));
    }

    @Test
    void allShardsFailingThrows() {
        var futures = List.of(
                CompletableFuture.<Long>failedFuture(new RuntimeException("失败1")),
                CompletableFuture.<Long>failedFuture(new RuntimeException("失败2")));
        assertThrows(IllegalStateException.class, () -> DistributedEventBusService.sumNumSub(futures));
    }

    @Test
    void emptyShardListReturnsZero() {
        assertEquals(0L, DistributedEventBusService.sumNumSub(List.of()));
    }

    @Test
    void allNullResultsThrows() {
        var futures = List.of(CompletableFuture.<Long>completedFuture(null), CompletableFuture.<Long>completedFuture(null));
        assertThrows(IllegalStateException.class, () -> DistributedEventBusService.sumNumSub(futures));
    }
}
