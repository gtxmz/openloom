package com.openloom.core.domain.ai;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * AI生成任务详情出参（含步骤全量）
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiRunDetailDTO extends AiRunListDTO {
    /**
     * 步骤列表（按序号升序）
     */
    private List<AiRunStepListDTO> steps;
}
