package com.openloom.core.domain.flow;

import java.util.List;

/**
 * 轻量工作流引擎的状态与类型常量（实体状态列均为字符串存储，此处统一取值避免裸字符串）
 */
public final class FlowConst {
    private FlowConst() {
    }

    // ==================== 实例状态 ====================
    /** 发起草稿（已保存未提交：实例停在开始节点，发起人持有待办任务） */
    public static final String STATE_DRAFT = "DRAFT";
    /** 进行中 */
    public static final String STATE_RUNNING = "RUNNING";
    /** 已通过（全部令牌消耗且到达结束节点） */
    public static final String STATE_APPROVED = "APPROVED";
    /** 已退回（退回至发起人待重提交） */
    public static final String STATE_REJECTED = "REJECTED";
    /** 已作废 */
    public static final String STATE_VOIDED = "VOIDED";
    /** 异常终止（条件全不中/代码任务异常等） */
    public static final String STATE_FAILED = "FAILED";
    /** 强制结束（管理员干预终结） */
    public static final String STATE_FORCE_FINISHED = "FORCE_FINISHED";
    /** 暂停等待插件（当前节点类型由插件提供但本节点未装载；插件恢复后自动续推） */
    public static final String STATE_PAUSED_WAIT_PLUGIN = "PAUSED_WAIT_PLUGIN";
    /**
     * 在途实例状态（存活口径：进行中/已退回；退回后待重提交仍算在途）：
     * 终态守卫、子实例级联作废、删除数据模型防护共用，禁止再散写内联状态列表。
     * 终态实例的节点冗余列由 finishInstance 写入最后到达节点名（正常通过=结束节点、人工作废=作废节点、
     * 强制结束/异常终止=终止时停留节点），不再清空
     */
    public static final List<String> INSTANCE_ALIVE_STATES = List.of(STATE_RUNNING, STATE_REJECTED);
    /**
     * 未终结实例状态（含发起草稿）：流程占用校验、模型/工作流删除防护共用——
     * 草稿同样持有实例与预留数据ID，删除业务模型或工作流前必须一并拦截。
     * 与「在途」口径不同：草稿不进在途统计、不参与直改互斥，故单独成集合。
     */
    public static final List<String> INSTANCE_UNFINISHED_STATES =
            List.of(STATE_DRAFT, STATE_RUNNING, STATE_REJECTED, STATE_PAUSED_WAIT_PLUGIN);

    // ==================== 令牌状态 ====================
    /** 推进中（位于某节点） */
    public static final String TOKEN_RUNNING = "RUNNING";
    /** 聚合节点停靠等待 */
    public static final String TOKEN_MERGE_WAIT = "MERGE_WAIT";
    /** 等待外部事件 */
    public static final String TOKEN_WAITING_EVENT = "WAITING_EVENT";
    /** 子流程执行中 */
    public static final String TOKEN_SUBPROCESS = "SUBPROCESS";
    /** 已消耗 */
    public static final String TOKEN_CONSUMED = "CONSUMED";
    /**
     * 并行分叉标记前缀：并行节点克隆令牌时把「产生它的分叉令牌ID」以该前缀写入激活边列表，
     * 聚合节点据此识别同一分叉组的兄弟令牌，避免兄弟分支先后到达时重复放行。
     * 标记不是边ID，不参与聚合节点入边求交。
     */
    public static final String FORK_MARK_PREFIX = "#fork:";

    /**
     * 判断激活边列表元素是否为分叉标记
     *
     * @param item 激活边列表元素
     * @return true=分叉标记
     */
    public static boolean isForkMark(String item) {
        return item != null && item.startsWith(FORK_MARK_PREFIX);
    }

    /**
     * 提取激活边列表中的分叉标记（即该令牌继承的全部分叉组）
     *
     * @param activatedEdges 激活边列表，可为空
     * @return 分叉标记列表
     */
    public static List<String> forkMarks(List<String> activatedEdges) {
        return activatedEdges == null ? List.of() : activatedEdges.stream().filter(FlowConst::isForkMark).toList();
    }

    // ==================== 节点执行记录状态 ====================
    /** 进行中 */
    public static final String NODE_RUNNING = "RUNNING";
    /** 已完成 */
    public static final String NODE_COMPLETED = "COMPLETED";
    /** 已退回（人工节点被退回时该轮记录置此状态） */
    public static final String NODE_REJECTED = "REJECTED";
    /** 已跳过（审批人解析为空等原因） */
    public static final String NODE_SKIPPED = "SKIPPED";

    // ==================== 任务状态 ====================
    /** 待办 */
    public static final String TASK_PENDING = "PENDING";
    /** 已办 */
    public static final String TASK_DONE = "DONE";
    /** 已取消 */
    public static final String TASK_CANCELLED = "CANCELLED";

    // ==================== 任务类型 ====================
    /** 常规任务 */
    public static final String KIND_NORMAL = "NORMAL";
    /** 加签派生任务 */
    public static final String KIND_ADD_SIGN = "ADD_SIGN";
    /** 转办派生任务 */
    public static final String KIND_TRANSFER = "TRANSFER";
    /** 退回/强制跳转回起点后给发起人的重提交任务（与正常发起产生的开始节点任务区分，OA 待办据此放行） */
    public static final String KIND_RESUBMIT = "RESUBMIT";

    // ==================== 操作动作（记录表/任务表通用） ====================
    public static final String ACTION_START = "start";
    /** 草稿首次提交：与退回后的重新提交共用 submit 接口，仅记录动作区分以给出不同文案 */
    public static final String ACTION_SUBMIT_FIRST = "submit_first";
    public static final String ACTION_SUBMIT = "submit";
    public static final String ACTION_ARRIVED = "arrived";
    public static final String ACTION_APPROVE = "approve";
    public static final String ACTION_REJECT = "reject";
    public static final String ACTION_TRANSFER = "transfer";
    public static final String ACTION_ADD_SIGN = "addSign";
    public static final String ACTION_CC = "cc";
    public static final String ACTION_SAVE = "save";
    public static final String ACTION_VOID = "void";
    /** 待办被批量取消（节点完成后的剩余任务、退回/终止清理等），供外部平台撤回待办 */
    public static final String ACTION_CANCEL = "cancel";
    public static final String ACTION_AUTO_PASS = "auto_pass";
    public static final String ACTION_AUTO_REJECT = "auto_reject";
    public static final String ACTION_SKIP = "skip";
    public static final String ACTION_FAIL = "fail";
    public static final String ACTION_FORCE_JUMP = "force_jump";
    public static final String ACTION_FORCE_END = "force_end";
    /** 触发等待事件（等待事件节点被外部事件推走，记录操作人与事件名） */
    public static final String ACTION_TRIGGER_EVENT = "trigger_event";
    /** 逐级审批：本轮审批人未达目标等级，转交其上级 */
    public static final String ACTION_LEVEL_ASCEND = "level_ascend";
    /** 逐级审批：链正常结束（到顶/命中环/超过轮次上限） */
    public static final String ACTION_LEVEL_CHAIN_END = "level_chain_end";

    // ==================== 逐级审批 ====================
    /** 逐级审批单节点最多转交轮次（防止上级环导致无限续轮） */
    public static final int LEVEL_CHAIN_MAX_ROUNDS = 50;
    /** 单次推进的最大跳数（纯自动节点环路保护，人工/等待节点会中断递归） */
    public static final int FLOW_MAX_ADVANCE_HOPS = 500;

    // ==================== 节点类型（对齐前端 WorkflowEditor/types.ts NodeType） ====================
    public static final String TYPE_START = "start";
    public static final String TYPE_END = "end";
    public static final String TYPE_VOID = "void";
    public static final String TYPE_MANUAL = "manual";
    public static final String TYPE_CONDITION = "condition";
    public static final String TYPE_PARALLEL = "parallel";
    public static final String TYPE_MERGE = "merge";
    public static final String TYPE_CC = "cc";
    public static final String TYPE_SUBPROCESS = "subprocess";
    public static final String TYPE_TASK = "task";
    public static final String TYPE_WAIT_EVENT = "waitEvent";
    public static final String TYPE_ANNOTATION = "annotation";

    // ==================== 超时动作 ====================
    public static final String TIMEOUT_AUTO_PASS = "auto_pass";
    public static final String TIMEOUT_AUTO_REJECT = "auto_reject";
    public static final String TIMEOUT_NOTIFY = "notify";

    // ==================== 人工节点空匹配策略 ====================
    /** 未匹配到审批人时的操作：跳过（节点自动放行并通知发起人） */
    public static final String EMPTY_ASSIGNEE_SKIP = "skip";
    /** 未匹配到审批人时的操作：报错（阻断本次操作并整体回滚；缺省） */
    public static final String EMPTY_ASSIGNEE_ERROR = "error";

    // ==================== 子流程 ====================
    /** 子流程触发（父节点进入子流程节点时的记录动作） */
    public static final String ACTION_SUBPROCESS_TRIGGER = "subprocess_trigger";
    /** 子流程被整体退回（父流程回退至上游人工节点的记录动作） */
    public static final String ACTION_SUBPROCESS_REJECT = "subprocess_reject";
    /** 子流程触发失败（父流程回退至上游人工节点的记录动作） */
    public static final String ACTION_SUBPROCESS_FAIL = "subprocess_fail";
    /** 子流程执行方式：同步（父令牌停靠等待子流程完成，缺省） */
    public static final String SUBPROCESS_MODE_SYNC = "sync";
    /** 子流程执行方式：异步（触发即走，父子互不感知） */
    public static final String SUBPROCESS_MODE_ASYNC = "async";
    /** 子实例发起人：父流程发起人（缺省） */
    public static final String SUBPROCESS_INITIATOR_PARENT = "parentInitiator";
    /** 子实例发起人：父流程当前节点执行人（系统推进时回落父流程发起人） */
    public static final String SUBPROCESS_INITIATOR_PREV_OPERATOR = "prevOperator";
    /** 子实例发起人：固定人员（取 initiatorUserId） */
    public static final String SUBPROCESS_INITIATOR_FIXED = "fixed";

    // ==================== 编辑流程暂存状态（sys_biz_data_pending.status） ====================
    /** 审批中（修改未生效，任务提交持续合并；存在性即编辑渠道标识） */
    public static final String EDIT_PENDING = "PENDING";
    /** 已生效（审批通过，载荷已写回业务行） */
    public static final String EDIT_APPLIED = "APPLIED";
    /** 已失效（非通过终态，修改不再生效；留档不删） */
    public static final String EDIT_INVALID = "INVALID";

    // ==================== 删除流程申请状态（sys_biz_data_delete.status） ====================
    /** 审批中（删除未生效，业务行保持原值；存在性即删除渠道标识） */
    public static final String DELETE_PENDING = "PENDING";
    /** 已生效（审批通过，业务行已删除） */
    public static final String DELETE_APPLIED = "APPLIED";
    /** 已失效（非通过终态，删除不再生效；留档不删） */
    public static final String DELETE_INVALID = "INVALID";

    // ==================== 发起草稿数据状态（sys_biz_flow_draft.status） ====================
    /** 草稿（仅保存未提交：业务行不存在） */
    public static final String DRAFT_STATUS_DRAFT = "DRAFT";
    /** 已提交审批中（业务行不存在，审批期间修改持续合并） */
    public static final String DRAFT_STATUS_PENDING = "PENDING";
    /** 已入库（审批通过，载荷已写入业务行） */
    public static final String DRAFT_STATUS_APPLIED = "APPLIED";
    /** 已失效（驳回后删除/作废/强制结束/异常终止，数据不再生效；留档不删） */
    public static final String DRAFT_STATUS_INVALID = "INVALID";

    // ==================== 人工节点审批人来源 ====================
    /** 审批人来源：发起人上级（默认） */
    public static final String ASSIGNEE_TYPE_LEVEL = "level";
    /** 审批人来源：数据模型字段人员 */
    public static final String ASSIGNEE_TYPE_MODEL = "model";
    /** 审批人来源：自定义配置（角色/岗位/部门/人员） */
    public static final String ASSIGNEE_TYPE_CUSTOM = "custom";
    /** 审批人来源：由上一节点指定人员（提交时弹窗选择，随本次请求一次性传入） */
    public static final String ASSIGNEE_TYPE_PREV = "prev";

    // ==================== 开始节点删除策略 ====================
    /** 任何情况都可以删除（草稿与退回态均可删） */
    public static final String DELETE_POLICY_ALWAYS = "always";
    /** 退回后不可删除（缺省；草稿可删、退回态不可删） */
    public static final String DELETE_POLICY_DRAFT_ONLY = "draftOnly";
    /** 任何情况都不可以删除（草稿与退回态均不可删） */
    public static final String DELETE_POLICY_NEVER = "never";
    /** 全部删除策略取值 */
    public static final List<String> DELETE_POLICIES =
            List.of(DELETE_POLICY_ALWAYS, DELETE_POLICY_DRAFT_ONLY, DELETE_POLICY_NEVER);

    /**
     * 删除策略归一：非法值与缺省一律按「退回后不可删」处理（前后端取值口径一致）
     *
     * @param policy 节点配置的删除策略（可为 null）
     * @return 合法删除策略
     */
    public static String normalizeDeletePolicy(String policy) {
        return policy != null && DELETE_POLICIES.contains(policy) ? policy : DELETE_POLICY_DRAFT_ONLY;
    }

    // ==================== 其他 ====================
    /** 审批方式：或签 */
    public static final String APPROVAL_OR = "or";
    /** 审批方式：会签 */
    public static final String APPROVAL_AND = "and";
    /** 超时扫描定时任务名（分钟级） */
    public static final String JOB_TIMEOUT_SCAN = "扫描超时流程";
    /** 超时扫描cron：每分钟 */
    public static final String CRON_TIMEOUT_SCAN = "0 * * * * ?";
}
