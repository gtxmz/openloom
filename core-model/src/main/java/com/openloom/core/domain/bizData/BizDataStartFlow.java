package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 保存业务数据时发起工作流的参数
 */
@Data
public class BizDataStartFlow {
    @NotNull(message = "工作流ID不能为空")
    private Long workflowId;
    /**
     * 流程标题（空则按业务名+单据号自动生成）
     */
    private String title;
    /**
     * 下一人工节点预指定处理人（nodeId→用户ID列表；来源=提交前探测弹窗，可为null）
     */
    private Map<String, List<Long>> nextAssignees;
}
