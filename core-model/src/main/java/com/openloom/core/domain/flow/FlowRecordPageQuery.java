package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 流程操作/意见记录分页查询（处理意见页签数据源）
 */
@Data
public class FlowRecordPageQuery {
    /**
     * 流程实例ID
     */
    @NotNull(message = "实例ID不能为空")
    private Long instanceId;
    /**
     * 页码（从1开始：1=最新一页记录，翻页向更早推进）
     */
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    /**
     * 每页行数
     */
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
}
