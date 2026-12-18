package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * AI生成步骤批量写入入参
 */
@Data
public class AiRunStepBatchDTO {
    /**
     * 所属任务id
     */
    @NotNull(message = "参数[任务id]不能为空")
    private Long runId;
    /**
     * 步骤列表（按序号幂等写入）
     */
    @NotEmpty(message = "参数[步骤列表]不能为空")
    @Validated
    private List<AiRunStepDTO> steps;
}
