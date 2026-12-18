package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 超管流程干预入参（强制跳转/强制结束共用）
 */
@Data
public class FlowInterveneDTO {
    /**
     * 流程实例ID
     */
    @NotNull(message = "实例ID不能为空")
    private Long instanceId;
    /**
     * 跳转目标节点ID（强制跳转必填，须为人工节点）
     */
    private String targetNodeId;
    /**
     * 干预意见（留痕）
     */
    @NotBlank(message = "干预意见不能为空")
    private String comment;
}
