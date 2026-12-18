package com.openloom.core.domain.monitor;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;
import java.util.List;
import com.openloom.core.kernel.common.SortPageInfo;

/**
 * 系统监控历史曲线查询（不分页，避免继承 SortPageInfo 带来的分页必填校验）
 */
@Data
public class MonitorSeriesQuery {
    /**
     * 采集节点ID
     */
    @NotNull(message = "节点不能为空")
    private Integer nodeId;
    /**
     * 采样时间范围（闭区间）
     */
    @NotNull(message = "时间范围不能为空")
    private List<LocalDateTime> time;
}
