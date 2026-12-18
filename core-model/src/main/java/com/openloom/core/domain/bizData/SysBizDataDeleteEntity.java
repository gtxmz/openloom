package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.bizData.proxy.SysBizDataDeleteEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据删除流程（删除申请，每实例至多一行）
 * <p>删除流程（对已有数据发起删除流程）发起时写本表、业务行零变更；实例到达 APPROVED 时由流程引擎
 * 兜底校验后删除业务行并把申请置 APPLIED，其余终态置 INVALID 留档。
 * 「存在 status=PENDING 的删除行」即删除渠道标识（见 IBizDataService.CancelChannel.DELETE）。
 * 发起时要求该数据无 RUNNING/REJECTED 在途实例（草稿不阻塞），审批通过前再做一次同口径兜底校验。</p>
 * <p>租户列由 CompEntity 提供（自动租户过滤）。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_delete", comment = "业务数据删除流程申请")
@TableIndex(name = "uk_bdd_instance", fields = {"instanceId"}, unique = true, comment = "每实例至多一行（删除行存在性即删除渠道标识）")
@TableIndex(name = "idx_bdd_data", fields = {"modelId", "dataId"}, comment = "按数据查删除流程")
@EasyAlias("bizDataDelete")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataDeleteEntity extends CompEntity implements ProxyEntityAvailable<SysBizDataDeleteEntity, SysBizDataDeleteEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "流程实例ID（每实例至多一行）")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务数据ID（动态表主键）")
    private Long dataId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：PENDING审批中/APPLIED已生效/INVALID已失效")
    private String status;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "删除申请标题（流程标题）")
    private String title;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "删除原因（发起人填写，审批页展示）")
    private String reason;
}
