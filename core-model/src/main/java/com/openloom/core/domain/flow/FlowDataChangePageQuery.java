package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 业务数据变更记录分页查询
 */
@Data
public class FlowDataChangePageQuery {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 数据模型ID
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 业务数据ID
     */
    @NotNull(message = "数据ID不能为空")
    private Long dataId;
}
