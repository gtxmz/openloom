package com.openloom.core.domain.notice;

/**
 * 公告/消息的接收范围类型
 */
public enum NoticeScopeType {
    // 全员（公开，不物化接收记录）
    ALL,
    // 指定部门（含子部门展开后物化接收记录）
    DEPT,
    // 指定人员（直接物化接收记录）
    USER
}
