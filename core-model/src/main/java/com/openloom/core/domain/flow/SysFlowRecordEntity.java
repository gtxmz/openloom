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
import com.openloom.core.domain.flow.proxy.SysFlowRecordEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 工作流操作与意见记录（发起/审批/退回/转办等全量操作流水，兼作处理意见时间线）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_record", comment = "工作流操作与意见记录")
@TableIndex(name = "idx_flow_record_instance", fields = {"instanceId"}, comment = "时间线与干预子查询")
@TableIndex(name = "idx_flow_record_action_instance", fields = {"action", "instanceId"}, comment = "干预实例反查（按动作取实例集合）")
@EasyAlias("flowRecord")
@EntityFileProxy
@FieldNameConstants
public class SysFlowRecordEntity extends Entity implements ProxyEntityAvailable<SysFlowRecordEntity, SysFlowRecordEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属流程实例ID")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "节点ID")
    private String nodeId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点名称")
    private String nodeName;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "操作人ID（系统自动操作为空）")
    private Long operatorId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "操作类型：start/submit/approve/reject/transfer/addSign/cc/save/void/auto_pass/auto_reject/skip/callback/fail")
    private String action;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "处理意见（富文本HTML，写入前统一经ContentSanitizer净化）")
    private String comment;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "扩展信息JSON（转办目标人/抄送人/降级说明等）")
    private String extra;
}
