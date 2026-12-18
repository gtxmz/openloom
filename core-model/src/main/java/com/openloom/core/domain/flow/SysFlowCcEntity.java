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
import com.openloom.core.domain.flow.proxy.SysFlowCcEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 工作流抄送记录（抄送节点/人工节点抄送操作的物化结果，一人一条）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_cc", comment = "工作流抄送记录")
@TableIndex(name = "idx_flow_cc_inst_user", fields = {"instanceId", "userId"}, comment = "参与判定")
@EasyAlias("flowCc")
@EntityFileProxy
@FieldNameConstants
public class SysFlowCcEntity extends Entity implements ProxyEntityAvailable<SysFlowCcEntity, SysFlowCcEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属流程实例ID")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "抄送来源节点ID")
    private String nodeId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "被抄送人用户ID")
    private Long userId;

    @TableColumn(kind = DynamicColumnKind.BOOLEAN, notNull = BoolDefault.TRUE, comment = "是否已查看")
    private Boolean isRead;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "查看时间")
    private LocalDateTime readTime;
}
