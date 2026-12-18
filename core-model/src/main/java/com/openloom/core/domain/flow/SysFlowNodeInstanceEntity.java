package com.openloom.core.domain.flow;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.flow.proxy.SysFlowNodeInstanceEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 工作流节点执行记录（节点每次进入生成一条：驳回重入/并行同名节点会产生多条，进度展示取最近记录聚合）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_node_instance", comment = "工作流节点执行记录")
@TableIndex(name = "idx_flow_node_inst_instance", fields = {"instanceId"}, comment = "按实例取节点执行记录")
@TableIndex(name = "idx_flow_node_inst_token", fields = {"tokenId"}, comment = "按令牌回写节点记录（事件触发/分支汇合）")
@EasyAlias("flowNodeInstance")
@EntityFileProxy
@FieldNameConstants
public class SysFlowNodeInstanceEntity extends Entity implements ProxyEntityAvailable<SysFlowNodeInstanceEntity, SysFlowNodeInstanceEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属流程实例ID")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "节点ID")
    private String nodeId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点名称")
    private String nodeName;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "节点类型：start/manual/end/void/condition/parallel/merge/cc/task/waitEvent/subprocess")
    private String nodeType;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：RUNNING进行中/COMPLETED已完成/REJECTED已退回/SKIPPED已跳过")
    private String state;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "进入该节点的令牌ID")
    private Long tokenId;

    @TableColumn(kind = DynamicColumnKind.DATETIME, notNull = BoolDefault.TRUE, comment = "进入时间")
    private LocalDateTime startTime;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "完成时间（未完成为空）")
    private LocalDateTime endTime;
}
