package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI生成任务按业务对象清空入参
 */
@Data
public class AiRunBizDeleteDTO {
    /**
     * 场景键
     */
    @NotBlank(message = "参数[场景键]不能为空")
    private String sceneKey;
    /**
     * 业务类型
     */
    @NotBlank(message = "参数[业务类型]不能为空")
    private String bizType;
    /**
     * 业务对象id
     */
    @NotNull(message = "参数[业务对象id]不能为空")
    private Long bizId;
}
