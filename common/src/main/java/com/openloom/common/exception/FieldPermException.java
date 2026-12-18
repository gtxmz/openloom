package com.openloom.common.exception;

/**
 * 流程节点字段权限冲突：提交的数据里含当前节点不可编辑字段的有效改动。
 *
 * <p>业务错误码统一是 500（见 {@link BusinessException}），前端无法按 code 区分，
 * 因此这里用固定 title「字段权限冲突」作为识别标记：前端捕获后弹窗引导用户刷新任务页，
 * 重新拉取最新权限而不是原地重试。改这个 title 必须同步改前端 bizFormPage 的 catch 分支。</p>
 */
public class FieldPermException extends BusinessException {
    /** 前端识别用的固定标题 */
    public static final String TITLE = "字段权限冲突";

    public FieldPermException(String msg) {
        super(TITLE, msg);
    }
}
