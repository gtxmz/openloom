package com.openloom.core.domain.configSync;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 候选清单差异项：候选对象字段 + 与正式区现状的差异状态。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class SyncCandidateDiffDTO extends SyncCandidateDTO {
    /**
     * 差异状态
     */
    private SyncCandidateDiffStatus diffStatus;
    /**
     * 差异状态中文名（后端给文案，避免前后端枚举映射漂移）
     */
    private String diffStatusLabel;
}
