package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 编辑流程单批编辑记录（sys_biz_data_pending.edits 列 JSON 的元素）：
 * 办理期间每次任务提交产生一批，审批通过（apply）时逐批转换为一条变更日志，
 * 变更人/变更时间归该批实际编辑人（A 提交归 A、B 办理期间修改归 B）
 */
@Data
public class BizDataPendingEdit {
    /**
     * 编辑人（本批提交时的登录人；脚本节点等无登录态场景为 null，展示为系统）
     */
    private Long editorId;
    /**
     * 实际编辑时间（本批落暂存的时间，非审批通过时间）
     */
    private LocalDateTime time;
    /**
     * 编辑人IP
     */
    private String ip;
    /**
     * 本批差量（与 sys_biz_data_change_log.diff 同构，apply 时原样转存为日志diff）
     */
    private BizDataChangeDiff diff;
}
