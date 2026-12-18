package com.openloom.common.exception;

/**
 * 业务数据并发修改冲突：提交携带的乐观锁基线版本与数据库当前版本不一致。
 *
 * <p>业务错误码统一是 500（见 {@link BusinessException}），前端无法按 code 区分，
 * 因此这里用固定 title「数据已被他人修改」作为识别标记。捕获后不能原地重试——重试用的仍是
 * 过期基线，必须重新加载表单拿到最新数据与版本号。改这个 title 必须同步改前端 bizFormPage 的 catch 分支。</p>
 */
public class ConcurrentModifyException extends BusinessException {
    /** 前端识别用的固定标题 */
    public static final String TITLE = "数据已被他人修改";

    public ConcurrentModifyException(String msg) {
        super(TITLE, msg);
    }
}
