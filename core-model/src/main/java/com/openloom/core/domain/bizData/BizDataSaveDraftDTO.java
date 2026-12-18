package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 保存发起草稿（「新增 → 保存」：不建业务行，只落未生效数据并生成 DRAFT 实例）
 */
@Data
public class BizDataSaveDraftDTO {
    /**
     * 业务ID（模型ID由服务端按业务主表反查）
     */
    @NotNull(message = "业务ID不能为空")
    private Long businessId;
    /**
     * 工作流ID（必须已发布）
     */
    @NotNull(message = "工作流ID不能为空")
    private Long workflowId;
    /**
     * 表单数据，key=数据库字段名（模型白名单校验）
     */
    @NotNull(message = "数据内容不能为空")
    private Map<String, Object> data;
    /**
     * 创建模式时前端申请的草稿容器ID：首次保存的幂等键，也是附件上下文迁移来源
     */
    private Long sourceDraftId;
    /**
     * 本次保存时已从表单移除的附件ID；随草稿累积，入库时统一清理
     */
    private List<Long> removedFileIds;
}
