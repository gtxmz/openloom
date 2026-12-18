package com.openloom.core.service.impl.bizQuery;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_MEMORY_OVERFLOW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出进度回调与节流规则的钉子。
 *
 * <p>钉住三组口径：①计行器每次累加后回调累计值（导出任务据此展示「已处理 N 行」），
 * 超限当批抛错且不再回调；②缓存快照刷新为「距上次≥1秒 或 累计行数增量≥500」，
 * 持久化行落库为「距上次≥3秒」，两者相互独立；③无回调时（同步导出路径）计行器照常工作。</p>
 *
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryExportProgressTest {

    @Test
    void counterReportsCumulativeRowsPerBatch() {
        var reported = new ArrayList<Integer>();
        var counter = new BizQueryService.ExportRowCounter(100, reported::add);
        counter.add(30);
        counter.add(70);
        //批次回调的是累计值而不是增量：前端进度直接展示即可
        assertEquals(List.of(30, 100), reported);
        assertEquals(100, counter.rows());
    }

    @Test
    void counterSkipsCallbackWhenExceedingLimit() {
        var reported = new ArrayList<Integer>();
        var counter = new BizQueryService.ExportRowCounter(5, reported::add);
        counter.add(5);
        var ex = assertThrows(BusinessException.class, () -> counter.add(1));
        //超限即中断，超限的批次不参与进度回调
        assertEquals(ERR_MEMORY_OVERFLOW, ex.getCode());
        assertEquals(List.of(5), reported);
    }

    @Test
    void counterWorksWithoutCallback() {
        //同步导出（不汇报进度）走单参构造，行为与原实现一致
        var counter = new BizQueryService.ExportRowCounter(3);
        counter.add(2);
        counter.add(1);
        assertEquals(3, counter.rows());
    }

    @Test
    void snapshotRefreshFollowsTimeOrRowStep() {
        //1秒未到且增量未到500：不刷新
        assertFalse(BizExportTaskService.shouldRefreshSnapshot(1_500, 1_000, 400, 0));
        //增量达到500：即使时间没到也刷新（小批量多批场景及时可见）
        assertTrue(BizExportTaskService.shouldRefreshSnapshot(1_500, 1_000, 500, 0));
        //距上次达到1秒：即使增量很小也刷新
        assertTrue(BizExportTaskService.shouldRefreshSnapshot(2_000, 1_000, 10, 0));
    }

    @Test
    void rowFlushFollowsThreeSecondInterval() {
        assertFalse(BizExportTaskService.shouldFlushRows(3_999, 1_000));
        assertTrue(BizExportTaskService.shouldFlushRows(4_000, 1_000));
    }
}
