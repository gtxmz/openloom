package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 查询监控统计条件：统计窗口内按（模型/场景/脚本/版本）聚合运行日志。
 */
@Data
public class BizQueryMonitorQuery {
    /**
     * 统计窗口开始时间（为空默认结束时间前 24 小时）
     */
    private LocalDateTime startTime;
    /**
     * 统计窗口结束时间（为空默认当前时间）
     */
    private LocalDateTime endTime;
    /**
     * 数据模型ID（为空统计全部模型）
     */
    private Long modelId;
    /**
     * 读场景：LIST/BY_IDS/LOOKUP/AGGREGATE（为空统计全部场景）
     */
    private String scene;
}
