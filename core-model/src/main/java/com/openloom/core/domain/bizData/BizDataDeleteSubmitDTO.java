package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 流程删除提交（对已有数据发起删除流程）：发起即落删除申请（业务行零变更），
 * 审批通过后由流程引擎兜底校验并删除业务行；由业务「删除」权限位放行。
 * <p>发起时要求该数据无 RUNNING/REJECTED 在途实例（草稿不阻塞），删除审批通过前再做一次同口径兜底校验。</p>
 */
@Data
public class BizDataDeleteSubmitDTO {
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    @NotNull(message = "数据ID不能为空")
    private Long dataId;
    @NotNull(message = "工作流ID不能为空")
    private Long workflowId;
    /**
     * 流程标题（可空：为空时按流程标题规则/数据行摘要生成）
     */
    private String title;
    /**
     * 删除原因（可空；审批页展示）
     */
    private String reason;
    /**
     * 下一人工节点预指定处理人（nodeId→用户ID列表；来源=提交前探测弹窗，可为null）
     */
    private Map<String, List<Long>> nextAssignees;
}
