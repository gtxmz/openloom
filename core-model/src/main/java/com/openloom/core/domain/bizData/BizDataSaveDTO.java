package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 新增业务数据（数据修改只能在工作流任务办理中完成，不再支持直改）
 */
@Data
public class BizDataSaveDTO {
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 提交幂等键：前端同一表单会话内复用，重复提交（双击/网络重试）返回首次结果，不重复创建数据与流程
     */
    private String requestId;
    /**
     * 数据内容，key=数据库字段名（模型白名单校验），value=字段值
     */
    @NotNull(message = "数据内容不能为空")
    private Map<String, Object> data;
    /**
     * 发起流程配置（必填）：平台不允许无流程直接新增，需要「直接生效」的场景配置无审批工作流
     */
    @NotNull(message = "发起流程配置不能为空")
    private BizDataStartFlow startFlow;
    /**
     * 创建模式时前端申请的草稿ID；保存成功后把草稿中的文件上下文迁移到真实数据行
     */
    private Long draftId;
    /**
     * 本次保存时已从表单移除的附件ID；保存成功后由服务端校验归属并清理
     */
    private List<Long> removedFileIds;
}
