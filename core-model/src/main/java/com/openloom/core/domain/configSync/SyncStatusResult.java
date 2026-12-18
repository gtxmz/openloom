package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 当前部署在配置同步中的角色状态：前端据此区分「测试区（发起同步）」与「正式区（等待同步）」。
 */
@Data
public class SyncStatusResult {
    /**
     * 是否处于配置冻结状态（冻结即正式区：业务配置只读，变更唯一来源是同步）
     */
    private boolean frozen;
    /**
     * 初始化清零的输入型确认文案（正式区展示给操作者照抄，避免前后端文案漂移）
     */
    private String confirmText;
}
