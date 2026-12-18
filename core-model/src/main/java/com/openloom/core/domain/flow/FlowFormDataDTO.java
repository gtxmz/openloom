package com.openloom.core.domain.flow;

import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 流程表单页数据（任务处理/实例详情共用：表单 + 权限 + 进度 + 意见一次返回）
 */
@Data
public class FlowFormDataDTO {
    /**
     * 页面模式：task=任务处理 / detail=只读详情 / create=发起（起始表单另走 bizData.getStartForm）。
     * 实例直开时由服务端按「当前登录人是否还有该实例的待办任务」判定，不接受前端指定
     */
    private String mode;
    /**
     * 流程实例ID（无实例时为null）
     */
    private Long instanceId;
    /**
     * 流程标题（实例冗余）
     */
    private String title;
    /**
     * 业务数据模型ID（前端切换详情路由用）
     */
    private Long modelId;
    /**
     * 业务ID（由实例上下文回填：URL 只带实例ID直开实例时，前端据此补齐业务参数）
     */
    private Long businessId;
    /**
     * 业务数据行ID（前端切换详情路由用）
     */
    private Long dataId;
    /**
     * 工作流ID（实例来源流程；前端按 workflowId:nodeId 匹配打印模板等场景）
     */
    private Long workflowId;
    /**
     * 实例状态（见 FlowConst.STATE_*）
     */
    private String state;
    /**
     * 当前任务所属节点ID（mode=task）
     */
    private String nodeId;
    /**
     * 当前任务所属节点名称（mode=task）
     */
    private String nodeName;
    /**
     * 当前节点操作权限（见前端 ManualPermission：reject/transfer/cc/save/addSign/void；同意恒允许）
     */
    private List<String> permissions;
    /**
     * 退回候选目标（仅当前节点允许退回时下发；候选唯一可直接提交，多个时由审批人选择后退回）。
     * 候选由后端按节点驳回策略计算：prev=最近前驱人工/开始节点、initiator=开始节点、specified=驳回线目标
     */
    private List<FlowRejectTargetDTO> rejectTargets;
    /**
     * 当前节点可编辑表单字段（列名白名单，空=不可编辑）。
     * 服务端按数据库当前值算出的首屏结果：含动态规则时，用户在前端改动条件依赖字段后
     * 需自行用 {@link #fieldPerm} 重新求值，后端在提交时以合并后的上下文兜底校验。
     */
    private List<String> editableFields;
    /**
     * 当前节点的字段权限配置（原样下发，供前端实时求值）；null=节点未启用字段权限，前端按 editableFields 处理
     */
    private FlowNodeProps.FieldPerm fieldPerm;
    /**
     * 当前登录用户的角色编码集合：前端按规则 when 里的角色条件实时求值（顺序覆盖）；
     * 空/NULL=无角色上下文，含角色条件的规则不命中
     */
    private List<String> fieldPermRoleCodes;
    /**
     * 角色编码→角色名称（仅「字段权限说明」展示用，不参与求值）
     */
    private Map<String, String> fieldPermRoleNames;
    /**
     * 表单视图schema（已合并基础视图与overrides；未配置视图时为null，前端回退字段自动渲染）
     */
    private Map<String, Object> schema;
    /**
     * 主表模型字段（无视图回退自动渲染表单时提供字段类型；含内置字段）
     */
    private List<SysBizDataModelFieldDTO> fields;
    /**
     * 子表模型key列表（子表物理表名；动态行等子表组件的数据按此key随主表数据提交）
     */
    private List<String> subModelKeys;
    /**
     * 业务数据行（key=列名）
     */
    private Map<String, Object> data;
    /**
     * {@link #data} 的乐观锁版本号：前端提交时原样带回 FlowOperateDTO.version，版本已被他人推进则提交失败。
     * <p>单独开字段而不是让前端从 data.version 取：data 在前端要过 pickMainModelData 只保留模型字段，
     * 内置列会被挑掉，隐式依赖它太脆。</p>
     */
    private Long version;
    /**
     * 流程进度（生效定义+节点状态，供流程图展示）
     */
    private FlowProgressDTO progress;
    /**
     * 当前登录人的待办任务ID（无则null；即默认办理的任务，同实例多条时取最新一条）
     */
    private Long myTaskId;
    /**
     * 当前登录人在本实例的全部待办任务（同实例并行会签/加签/退回可多条）。
     * 仅用于页面内切换办理，不参与页面模式判定；无待办时为空列表
     */
    private List<FlowPendingTaskDTO> myPendingTasks;
    /**
     * 父流程实例ID（子流程实例才有值；子实例页父流程链接用）
     */
    private Long parentInstanceId;
    /**
     * 父流程标题（子流程实例才有值）
     */
    private String parentTitle;
    /**
     * 子流程实例列表（本实例为父流程时的子流程区块；无子实例时为空列表）
     */
    private List<FlowChildInstanceDTO> children;
    /**
     * 任务已被处理降级标记：true 时仅填充 instanceId/title/modelId/dataId，前端转只读详情；正常加载为null
     */
    private Boolean taskProcessed;
    /**
     * 业务模型已被删除降级标记：true 时仅填充实例与任务基础字段，前端展示可读提示；正常加载为null
     */
    private Boolean modelMissing;
    /**
     * 编辑流程在途标记：true=该数据的修改审批中（正式数据仍是旧值）；发起草稿/新增未入库不算编辑在途，恒为 false。
     * task 模式本页 data 为待生效的暂存值（页顶提示"审批通过后生效"）；
     * detail 模式 data 恒为正式值，仅据此显示"修改审批中"提示条
     */
    private Boolean pendingEdit;
    /**
     * 未生效数据标记：true=实例为发起草稿或「审批通过后入库」的在途实例，业务主表尚无对应数据行，
     * {@link #data} 取自未生效数据表；前端据此隐藏业务编辑/删除等入口
     */
    private Boolean dataUnapplied;
    /**
     * 删除是否连带删除业务数据：true=新增数据已入库且开始节点开启「同步删除业务数据」（删除流程同时删除业务行），
     * false/null=发起草稿（无业务行）、编辑流程（业务行保留旧值）或开始节点关闭了该开关（业务行保留）。
     * 仅开始节点任务下发，供确认弹窗区分文案
     */
    private Boolean deleteDataOnCancel;
    /**
     * 删除流程标记：true=本实例为业务数据删除流程（审批通过后删除数据）。
     * task 模式下表单页只展示「删除审批」提示与批准/退回，不渲染可编辑表单（data/schema/permissions 为空）；
     * detail 模式同样不展示业务数据（数据可能已被删除）。正常流程为 null
     */
    private Boolean deleteFlow;
    /**
     * 删除原因（发起删除流程时填写；仅 {@link #deleteFlow} 为 true 时下发，供审批页展示）
     */
    private String deleteReason;
    /**
     * 业务模型存储类型：LOCAL 平台库（默认，空视为LOCAL）/ EXTERNAL 外部只读数据源；
     * 前端据此隐藏保存/提交等写入入口
     */
    private String storageType;
}
