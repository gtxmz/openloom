package com.openloom.core.service.impl.notice;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 流程消息已读清理的保留期判定测试。
 *
 * <p>保留天数直接决定「哪些已读消息会被清理」：0 或负数必须视为不清理（不能把 now 当截止时间），
 * null（配置缺失）同样不清理；正数按天回推。不连库，只钉死这层语义。</p>
 */
class NoticeReadCleanupTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 27, 10, 0, 0);

    @Test
    void nullDaysMeansNoCleanup() {
        assertNull(NoticeReadCleanupService.deadlineOf(null, NOW));
    }

    @Test
    void zeroDaysMeansNoCleanup() {
        assertNull(NoticeReadCleanupService.deadlineOf(0, NOW));
    }

    @Test
    void negativeDaysMeansNoCleanup() {
        assertNull(NoticeReadCleanupService.deadlineOf(-5, NOW));
    }

    @Test
    void positiveDaysSubtractsFromNow() {
        assertEquals(NOW.minusDays(30), NoticeReadCleanupService.deadlineOf(30, NOW));
        assertEquals(NOW.minusDays(1), NoticeReadCleanupService.deadlineOf(1, NOW));
        assertEquals(NOW.minusDays(365), NoticeReadCleanupService.deadlineOf(365, NOW));
    }
}