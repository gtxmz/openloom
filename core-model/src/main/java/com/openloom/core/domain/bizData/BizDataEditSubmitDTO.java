package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 流程编辑提交（对已有数据发起编辑流程）：提交即落库——同事务先写数据行（变更留痕归属新实例）、
 * 再按预生成实例ID发起流程；由业务「流程编辑」权限位放行
 */
@Data
public class BizDataEditSubmitDTO {
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    @NotNull(message = "数据ID不能为空")
    private Long dataId;
    @NotNull(message = "工作流ID不能为空")
    private Long workflowId;
    /**
     * 数据内容，key=数据库字段名（模型白名单校验），value=字段值
     */
    @NotNull(message = "数据内容不能为空")
    private Map<String, Object> data;
    /**
     * 乐观锁基线版本号（读取详情行时的版本值；模型无版本列时可空）
     */
    private Long version;
    /**
     * 创建模式时前端申请的草稿ID；保存成功后把草稿中的文件上下文迁移到真实数据行
     */
    private Long draftId;
    /**
     * 下一人工节点预指定处理人（nodeId→用户ID列表；来源=提交前探测弹窗，可为null）
     */
    private Map<String, List<Long>> nextAssignees;
    /**
     * 本次保存时已从表单移除的附件ID；随编辑内容暂存，审批生效后才清理
     */
    private List<Long> removedFileIds;
}
