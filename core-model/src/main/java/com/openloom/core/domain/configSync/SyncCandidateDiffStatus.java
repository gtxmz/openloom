package com.openloom.core.domain.configSync;

import lombok.Getter;

/**
 * 候选清单的差异状态：由源侧摘要与正式区现状摘要逐项比对得出，不使用任何持久化标记。
 */
@Getter
public enum SyncCandidateDiffStatus {
    /**
     * 正式区不存在同 ID 对象（同步将新增）
     */
    NEW("新增"),
    /**
     * 正式区同 ID 但业务键不同（同步将阻断，须人工清理）
     */
    CONFLICT("冲突"),
    /**
     * 业务键相同但内容不同（同步将覆盖）
     */
    CHANGED("变更"),
    /**
     * 内容一致（默认隐藏）
     */
    SAME("一致");

    /**
     * 中文名称（预览与前端展示使用）
     */
    private final String label;

    SyncCandidateDiffStatus(String label) {
        this.label = label;
    }
}
