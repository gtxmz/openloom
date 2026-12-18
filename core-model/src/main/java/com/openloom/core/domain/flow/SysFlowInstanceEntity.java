package com.openloom.core.domain.flow;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.flow.proxy.SysFlowInstanceEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 工作流流程实例（一次业务数据发起的完整流转，定义按 workflowVersion 引用版本行实时读取）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_instance", comment = "工作流流程实例")
@TableIndex(name = "idx_flow_inst_model_data", fields = {"compId", "modelId", "dataId", "id"}, comment = "表单反查变更热路径（id兜底排序）")
@TableIndex(name = "idx_flow_inst_initiator", fields = {"compId", "initiatorId"}, comment = "我的发起列表")
@TableIndex(name = "idx_flow_inst_model_state", fields = {"compId", "modelId", "state"}, comment = "业务列表流程状态筛选")
@TableIndex(name = "idx_flow_inst_business", fields = {"compId", "businessId", "id"}, comment = "流程干预按业务筛选（id兜底排序）")
@TableIndex(name = "idx_flow_inst_parent", fields = {"compId", "parentInstanceId", "id"}, comment = "父子实例查询与级联作废（id兜底排序）")
@TableIndex(name = "idx_flow_inst_state", fields = {"compId", "state", "id"}, comment = "管理端按状态筛选（id兜底排序）")
@TableIndex(name = "idx_flow_inst_start_time", fields = {"compId", "startTime", "id"}, comment = "时间范围筛选（id兜底排序）")
@EasyAlias("flowInstance")
@EntityFileProxy
@FieldNameConstants
public class SysFlowInstanceEntity extends CompEntity implements ProxyEntityAvailable<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属业务ID")
    private Long businessId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务数据ID（动态表主键）")
    private Long dataId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "工作流ID")
    private Long workflowId;

    @TableColumn(kind = DynamicColumnKind.INT, notNull = BoolDefault.TRUE, comment = "发起时工作流的生效版本号")
    private Integer workflowVersion;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "流程标题（单据号/发起标题）")
    private String title;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "发起人ID")
    private Long initiatorId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：RUNNING进行中/APPROVED已通过/REJECTED已退回/VOIDED已作废/FAILED异常终止")
    private String state;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 500,
            comment = "当前节点名称（在途=存活节点，逗号分隔；终态=最后到达节点，列表展示冗余）")
    private String currentNodeNames;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "父流程实例ID（子流程实例才有值）")
    private Long parentInstanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "父流程中子流程节点ID（子流程实例才有值）")
    private String parentNodeId;

    @TableColumn(kind = DynamicColumnKind.DATETIME, notNull = BoolDefault.TRUE, comment = "发起时间")
    private LocalDateTime startTime;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "结束时间（未结束为空）")
    private LocalDateTime endTime;
}
