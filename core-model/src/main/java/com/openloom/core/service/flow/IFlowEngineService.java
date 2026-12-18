package com.openloom.core.service.flow;

import com.openloom.core.domain.flow.FlowAdminTransferDTO;
import com.openloom.core.domain.flow.FlowAdminTransferResultDTO;
import com.openloom.core.domain.flow.FlowInterveneDTO;
import com.openloom.core.domain.flow.FlowOperateDTO;
import com.openloom.core.domain.flow.FlowPrevAssigneeDTO;
import com.openloom.core.domain.flow.FlowProbeDTO;
import com.openloom.core.domain.flow.FlowRejectTargetDTO;
import com.openloom.core.domain.flow.FlowStartMode;
import com.openloom.core.domain.flow.FlowStartResult;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;

import java.util.List;
import java.util.Map;
import com.openloom.core.service.bizData.IBizDataService;

/**
 * 轻量工作流引擎：令牌驱动推进，支持设计器全部节点类型（起始/人工/条件/并行/聚合/抄送/子流程/代码任务/等待事件/结束/作废）
 */
public interface IFlowEngineService {

    /**
     * 发起流程（新增业务数据保存成功后同事务调用）：创建实例与初始令牌，从开始节点推进
     * （创建第一个待办或自动流转），并回填 sys_biz_flow_rel.instance_id
     *
     * @param workflowId    工作流ID（必须已发布）
     * @param businessId    业务ID
     * @param modelId       数据模型ID
     * @param dataId        业务数据ID（动态表主键）
     * @param title         流程标题（为空时按工作流名自动生成）
     * @param preInstanceId 预生成的实例ID（null 时由插入拦截器雪花生成）。调用方需「先按实例ID写业务留痕、
     *                      再发起流程」的场景必须传入（如流程编辑提交——变更日志归属实例ID须与实例一致）
     * @param nextAssignees 下一人工节点预指定处理人（nodeId→用户ID列表，来源=提交前探测弹窗；可为null），
     *                      令牌推进到达「由上一节点指定人员」节点时一次性消费（不落库）
     * @return 流程实例ID
     */
    Long startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title, Long preInstanceId,
                   Map<String, List<Long>> nextAssignees);

    /**
     * 按指定模式发起流程：{@link FlowStartMode#DIRECT} 与
     * {@link #startFlow(Long, Long, Long, Long, String, Long, Map)} 行为完全一致；
     * {@link FlowStartMode#PENDING_INITIATOR} 则令牌停在开始节点、发起人自持一条待办，
     * 发起人调 {@link #submit} 后才推进到审批节点（外部接入模块「先确认后审批」场景使用）
     *
     * @param workflowId    工作流ID（必须已发布）
     * @param businessId    业务ID
     * @param modelId       数据模型ID
     * @param dataId        业务数据ID
     * @param title         流程标题
     * @param preInstanceId 预生成的实例ID（null 时由插入拦截器雪花生成）
     * @param nextAssignees 下一人工节点预指定处理人（可为null）
     * @param mode          发起模式（null 按 DIRECT 处理）
     * @return 发起结果（实例ID + 发起人待办任务ID，后者仅在 PENDING_INITIATOR 模式非空）
     */
    FlowStartResult startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title, Long preInstanceId,
                              Map<String, List<Long>> nextAssignees, FlowStartMode mode);

    /**
     * 取消「先停在发起人待办」的流程（{@link FlowStartMode#PENDING_INITIATOR} 发起后、发起人提交前）：
     * 校验任务归属、节点为开始节点、实例进行中且尚未推进（除开始节点外无节点执行记录与办理记录），
     * 物理删除实例及其任务/节点/令牌/记录/抄送/关联痕迹。
     * <p>与 {@link #cancelDraft} 的区别：不涉及业务数据渠道判定、未生效数据与附件清理，
     * 供外部接入模块在自有数据表中自行处理业务行。</p>
     *
     * @param taskId     开始节点的待办任务ID（必传）
     * @param instanceId 实例ID（必传，须与任务所属实例一致）
     */
    void cancelPendingStart(Long taskId, Long instanceId);

    /**
     * 创建发起草稿实例（「新增 → 保存」专用）：实例置 DRAFT 停在开始节点，发起人持有一条待办任务，
     * 不写发起记录、不发事件/站内信、不推进令牌；数据载荷由 {@link IBizDataService#saveDraft} 写入未生效数据表
     *
     * @param workflowId 工作流ID（必须已发布）
     * @param businessId 业务ID
     * @param modelId    数据模型ID
     * @param dataId     预留业务数据ID（草稿提交入库时作主键）
     * @param title      流程标题
     * @return 草稿实例ID
     */
    Long createDraftInstance(Long workflowId, Long businessId, Long modelId, Long dataId, String title);

    /**
     * 删除流程（发起人自助）：校验任务归属，并按开始节点 deletePolicy（实时读版本行）判定当前状态是否可删；
     * 物理删除实例及其任务/节点/令牌/流程记录/抄送/关联记录；未生效数据、新增已入库的业务数据
     * 与上下文附件由业务层同事务清理；编辑渠道保留业务行旧值；不发站内信与流程事件
     *
     * @param taskId     开始节点的待办任务ID（必传）
     * @param instanceId 实例ID（必传，须与任务所属实例一致）
     */
    void cancelDraft(Long taskId, Long instanceId);

    /**
     * 探测本次提交推进将到达的「由上一节点指定人员」节点（提交前弹窗选择处理人）。
     * <p>只读模拟：先按完成条件判定本节点办结后是否放行，放行则从本节点前向模拟推进——
     * 条件节点按同款 SnEL 规则选边、并行节点全分支、抄送/任务节点继续；
     * 遇人工节点（prev 类型收集后停止该路径）、等待事件/子流程/聚合/结束/作废节点停止。
     * 探测异常降级返回空列表（不打断提交），真正到达时无预置按节点「未匹配到人员的操作」处理。</p>
     *
     * @param dto 探测入参（taskId+instanceId 审批/重提交模式 或 workflowId 发起/编辑模式）
     * @return 待指定处理人的人工节点列表（无则空列表）
     */
    List<FlowPrevAssigneeDTO> probePrevAssignees(FlowProbeDTO dto);

    /**
     * 同意（仅存节点 formFields 白名单字段，按完成条件评估节点是否结束）
     *
     * @param dto 操作参数（taskId必传，data可选，comment可选）
     * @return true=操作后实例中仍有分配给当前用户的办理中任务（并行分支/加签链场景），false=已无我的任务
     */
    boolean approve(FlowOperateDTO dto);

    /**
     * 退回（按节点驳回策略计算候选目标：上一节点/发起人/指定节点（驳回线目标）；候选唯一直接退回，
     * 多个时须由 dto.targetNodeId 指定；意见必填）
     *
     * @param dto 操作参数（taskId/comment必传；候选多于一个时 targetNodeId 必传）
     * @return true=操作后实例中仍有分配给当前用户的办理中任务（并行分支/加签链场景），false=已无我的任务
     */
    boolean reject(FlowOperateDTO dto);

    /**
     * 查询任务当前节点的退回候选目标（任务详情下发，供审批人在多个候选时选择）
     *
     * @param taskId 待办任务ID（须为待办状态）
     * @return 候选目标列表（按策略顺序、按节点去重；无可选目标时为空列表）
     */
    List<FlowRejectTargetDTO> listRejectTargets(Long taskId);

    /**
     * 转办（原任务取消，目标人新任务占原名额）
     *
     * @param dto 操作参数（taskId/assigneeIds单人必传）
     */
    void transfer(FlowOperateDTO dto);

    /**
     * 管理员批量转办（超管干预）：跨实例把指定待办统一转交给目标人。
     * 按实例分组逐组独立事务处理，组内异常整组回滚并逐条记失败，跨实例互不影响
     *
     * @param dto 转办参数（taskIds/targetUserId必传）
     * @return 成功条数与失败明细
     */
    FlowAdminTransferResultDTO adminTransfer(FlowAdminTransferDTO dto);

    /**
     * 单实例批量转办（adminTransfer 分组调用的自调用入口，带实例锁与独立事务）：
     * 目标人已是某待办办理人的任务逐条跳过并返回失败明细，其余任务全部转办
     *
     * @param instanceId   流程实例ID（锁粒度与事务边界）
     * @param taskIds      该实例下的待转办任务ID（非空）
     * @param targetUserId 目标办理人ID
     * @param comment      转办意见（已净化，可空）
     * @return 逐条跳过的失败明细（成功项不返回）
     */
    List<FlowAdminTransferResultDTO.Fail> adminTransferInstance(Long instanceId, List<Long> taskIds,
                                                               Long targetUserId, String comment);

    /**
     * 加签（仅会签且权限允许，新增加签任务）
     *
     * @param dto 操作参数（taskId/assigneeIds多人必传）
     */
    void addSign(FlowOperateDTO dto);

    /**
     * 暂存（仅保存表单数据不动流程）
     *
     * @param dto 操作参数（taskId/data必传）
     * @return 写入后的版本号；未写库时原样返回 dto 携带的基线版本。
     *         暂存不重新加载页面，且基线过期但改动不相交时会自动重放到当前版本（版本号可能跳变），
     *         前端只能靠这个返回值校准本地基线
     */
    Long save(FlowOperateDTO dto);

    /**
     * 抄送（物化抄送记录并通知，不动流程）
     *
     * @param dto 操作参数（taskId/assigneeIds多人必传）
     */
    void cc(FlowOperateDTO dto);

    /**
     * 作废（实例终止，全部待办取消，意见必填）
     *
     * @param dto 操作参数（taskId/comment必传）
     */
    void voidInstance(FlowOperateDTO dto);

    /**
     * 重新提交（退回至发起人后由发起人重提交，令牌从开始节点重新前进，条件重新评估）
     *
     * @param dto 操作参数（taskId必传，data可选，仅存开始节点 formFields）
     */
    void submit(FlowOperateDTO dto);

    /**
     * 触发等待事件（恢复该实例中等待同名事件的令牌继续推进）。
     * 权限：超管、发起人、当前等待节点在办人；事件名须为该等待节点配置中声明的事件（抄送人/历史办理人不放行）
     *
     * @param eventName  事件名称（必传）
     * @param instanceId 实例ID（必传）
     * @return 恢复的令牌数
     */
    int triggerEvent(String eventName, Long instanceId);

    /**
     * 插件恢复后续推：扫描暂停等待该插件的实例（PAUSED_WAIT_PLUGIN），把停在插件节点的令牌重新推进
     *
     * @param pluginId 插件ID
     * @return 成功恢复的实例数
     */
    int resumePausedForPlugin(String pluginId);

    /**
     * 超时自动通过（系统身份；内部按任务所属实例持实例级锁后执行，与人工审批互斥）
     *
     * @param taskId 待办任务ID（必传）
     */
    void autoPass(Long taskId);

    /**
     * 超时自动退回（系统身份，按节点驳回策略；内部按任务所属实例持实例级锁后执行，与人工审批互斥）
     *
     * @param taskId 待办任务ID（必传）
     */
    void autoReject(Long taskId);

    /**
     * 自动通过的实际执行入口（内部方法）：仅在已持有对应实例级锁时由 autoPass 经代理调用，
     * 使 @Lock 与 @Transaction 生效，禁止外部直接调用。
     *
     * @param taskId     待办任务ID
     * @param instanceId 任务所属实例ID（锁key）
     */
    void autoPassLocked(Long taskId, Long instanceId);

    /**
     * 自动退回的实际执行入口（内部方法）：仅在已持有对应实例级锁时由 autoReject 经代理调用，
     * 使 @Lock 与 @Transaction 生效，禁止外部直接调用。
     *
     * @param taskId     待办任务ID
     * @param instanceId 任务所属实例ID（锁key）
     */
    void autoRejectLocked(Long taskId, Long instanceId);

    /**
     * 获取实例引用的版本定义原文（实时读取）：实例只保留版本号引用，定义以版本行为唯一真源
     *
     * @param instance 流程实例
     * @return 定义原文JSON（不为空，版本引用或版本行缺失时报错）
     */
    String effectiveDefinitionJson(SysFlowInstanceEntity instance);

    /**
     * 强制跳转（超管干预）：取消全部待办、关闭运行中节点记录，令牌收敛至目标人工节点并重建任务
     *
     * @param dto 干预参数（instanceId/targetNodeId/comment必传，目标须为人工节点）
     */
    void forceJump(FlowInterveneDTO dto);

    /**
     * 强制结束（超管干预）：实例置 FORCE_FINISHED 终态，全部待办取消并通知发起人，意见必填
     *
     * @param dto 干预参数（instanceId/comment必传）
     */
    void forceEnd(FlowInterveneDTO dto);
}
