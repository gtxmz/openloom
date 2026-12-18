package com.openloom.core.domain.flow;

/**
 * 流程发起模式：决定发起后令牌是否立即推进
 */
public enum FlowStartMode {

    /**
     * 直接推进到第一个审批节点（历史行为，默认）
     */
    DIRECT,

    /**
     * 令牌停在开始节点，发起人自持一条待办，发起人提交后才推进到审批节点
     */
    PENDING_INITIATOR;

    /**
     * 按名称解析发起模式（空值与未知值回落默认模式）
     *
     * @param value 模式名称
     * @return 发起模式
     */
    public static FlowStartMode from(String value) {
        if (value == null || value.isBlank()) {
            return DIRECT;
        }
        for (var mode : values()) {
            if (mode.name().equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        return DIRECT;
    }
}
