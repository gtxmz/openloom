package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizData.proxy.SysBizFlowRelEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据与工作流的关联记录（工作流引擎落地前先记录发起动作，instanceId 预留回填）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_flow_rel", comment = "业务数据与工作流的关联记录")
@TableIndex(name = "idx_biz_flow_rel_instance", fields = {"instanceId"}, comment = "syncFlowRel 回写路径")
@EasyAlias("bizFlowRel")
@EntityFileProxy
@FieldNameConstants
public class SysBizFlowRelEntity extends Entity implements ProxyEntityAvailable<SysBizFlowRelEntity, SysBizFlowRelEntityProxy> {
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

    @TableColumn(kind = DynamicColumnKind.ID, comment = "流程实例ID（工作流引擎落地后回填）")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "状态（预留：RUNNING已发起等）")
    private String state;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "当前节点名称（预留）")
    private String currentNodeName;
}
