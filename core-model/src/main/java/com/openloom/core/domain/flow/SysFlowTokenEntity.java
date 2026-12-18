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
import com.openloom.core.domain.flow.proxy.SysFlowTokenEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 工作流令牌（实例推进载体：并行分支各持一令牌，聚合节点停靠多令牌，全部消耗则实例结束）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_token", comment = "工作流令牌")
@TableIndex(name = "idx_flow_token_instance", fields = {"instanceId"}, comment = "引擎按实例扫令牌")
@EasyAlias("flowToken")
@EntityFileProxy
@FieldNameConstants
public class SysFlowTokenEntity extends Entity implements ProxyEntityAvailable<SysFlowTokenEntity, SysFlowTokenEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属流程实例ID")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "当前所在节点ID")
    private String nodeId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：RUNNING推进中/MERGE_WAIT聚合等待/WAITING_EVENT等待事件/SUBPROCESS子流程中/CONSUMED已消耗")
    private String state;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "该令牌已激活的边ID列表JSON（聚合节点activated过滤用）")
    private String activatedEdges;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "等待的事件名称（WAITING_EVENT状态用）")
    private String waitingEvent;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "子流程实例ID（SUBPROCESS状态用）")
    private Long subInstanceId;
}
