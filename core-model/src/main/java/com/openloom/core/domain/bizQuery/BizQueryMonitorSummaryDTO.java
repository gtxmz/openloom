package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 查询监控统计结果：监控页表格数据源。
 */
@Data
public class BizQueryMonitorSummaryDTO {
    /**
     * 按（模型/场景/脚本/版本）聚合的统计行
     */
    private List<BizQueryMonitorItemDTO> items;
    /**
     * 现存数据最早桶起点（当前租户，受模型/场景筛选，不受时间窗限制；无数据为 null）
     */
    private LocalDateTime earliestTime;
    /**
     * 现存数据最晚桶起点（当前租户，受模型/场景筛选，不受时间窗限制；无数据为 null）
     */
    private LocalDateTime latestTime;
}
