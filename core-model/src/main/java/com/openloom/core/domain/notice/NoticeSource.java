package com.openloom.core.domain.notice;

/**
 * 公告/消息的来源：区分人工发送与工作流自动发送。
 * <p>通知管理（发送公告消息）界面只维护人工发送的内容，
 * 工作流脚本自动推送的消息量大且不可编辑，混在列表中会淹没人工发布的内容。</p>
 */
public enum NoticeSource {
    /**
     * 人工发送（通知管理界面新增/编辑）
     */
    MANUAL,
    /**
     * 工作流自动发送（流程脚本调用站内消息推送）
     */
    FLOW
}
