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
import com.openloom.core.domain.flow.proxy.SysBizFlowDraftEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据发起草稿（未生效数据，每实例至多一行）
 * <p>发起场景「保存」只写本表、不建业务行：实例停在开始节点（DRAFT），发起人持有重提交任务；
 * 提交时按业务开关决定立即建业务行（本行删除）或延后入库（本行置 PENDING，审批通过时以预留
 * {@code dataId} 建行并置 APPLIED）；作废/强制结束/异常终止置 INVALID 留档不删。</p>
 * <p>与编辑流程暂存 {@link SysBizDataPendingEntity} 的分工：本表承担「业务行尚不存在」的发起场景，
 * 不涉及写入基准版本与逐批变更日志；编辑流程仍走 pending 表，两者互不影响。</p>
 * <p>租户列由 CompEntity 提供（自动租户过滤），无上下文链路通过 IGNORE_COMP 跳过过滤。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_flow_draft", comment = "业务数据发起草稿（未生效数据）")
@TableIndex(name = "uk_bfd_instance", fields = {"instanceId"}, unique = true, comment = "每实例至多一行")
@TableIndex(name = "uk_bfd_source", fields = {"sourceDraftId"}, unique = true, comment = "前端草稿容器ID：保存幂等键")
@TableIndex(name = "idx_bfd_data", fields = {"modelId", "dataId"}, comment = "按预留业务数据ID检索")
@EasyAlias("bizFlowDraft")
@EntityFileProxy
@FieldNameConstants
public class SysBizFlowDraftEntity extends CompEntity implements ProxyEntityAvailable<SysBizFlowDraftEntity, SysBizFlowDraftEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "流程实例ID（每实例至多一行）")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务ID")
    private Long businessId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "预留业务数据ID（入库时作主键）")
    private Long dataId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            comment = "状态：DRAFT草稿/PENDING已提交待入库/APPLIED已入库/INVALID已失效")
    private String status;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "展示形态表单JSON（含子表数组）")
    private String data;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "待清理附件ID JSON：表单中移除、入库后需删除的 fileId 列表")
    private String removedFileIds;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "单据号（提交时取号，入库时写入业务行）")
    private String billNo;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "前端创建模式草稿容器ID（保存幂等键；创建后不变）")
    private Long sourceDraftId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "数据CAS版本：每次保存/办理提交+1")
    private Long version;
}
