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
import com.openloom.core.domain.flow.proxy.SysBizDataPendingEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据编辑流程暂存（审批通过后生效的修改载荷，每实例至多一行）
 * <p>编辑流程（对已有数据发起编辑流程）提交与办理期间的修改只写本表、不写业务行；
 * 实例到达 APPROVED 时由流程引擎把载荷写回业务行（APPLIED），其余终态置 INVALID。
 * 发起/建档流程不走本表（边填边存语义不变），因此「存在 status=PENDING 的暂存行」即编辑渠道标识。</p>
 * <p>双版本语义：{@code version} 是暂存自身的 CAS 计数（办理期每次任务提交 +1，与业务行版本解耦）；
 * {@code baseVersion} 是发起时业务行的写入基准版本，生效（apply）时作为 expectedVersion 参与业务行的
 * 乐观锁与不相交合并判定——两者不可互相推断，各自的冲突口径独立。</p>
 * <p>租户列由 CompEntity 提供（自动租户过滤），无上下文链路通过 IGNORE_COMP 跳过过滤。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_pending", comment = "业务数据编辑流程暂存")
@TableIndex(name = "uk_bdp_instance", fields = {"instanceId"}, unique = true, comment = "每实例至多一行（暂存行存在性即编辑渠道标识）")
@EasyAlias("bizDataPending")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataPendingEntity extends CompEntity implements ProxyEntityAvailable<SysBizDataPendingEntity, SysBizDataPendingEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "流程实例ID（每实例至多一行）")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务数据ID（动态表主键）")
    private Long dataId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：PENDING审批中/APPLIED已生效/INVALID已失效")
    private String status;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "生效期CAS基准：发起时业务行的写入基准版本，apply 时作为 expectedVersion 写回")
    private Long baseVersion;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "办理期CAS计数：办理期间每次任务提交+1（与业务行版本解耦）")
    private Long version;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "展示形态合并JSON：业务行 merge 各次提交载荷后的完整行（含子表数组）")
    private String data;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "意图键JSON：累计提交过的字段键（主表列名+子表code），apply 时按此子集从 data 提取载荷")
    private String intents;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "编辑批次JSON：每次任务提交一批{editorId,time,ip,diff}，apply 时逐批生成变更日志（创建人/时间归实际编辑人）")
    private String edits;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "待清理附件ID JSON：编辑期间从表单移除、审批生效后需删除的 fileId 列表")
    private String removedFileIds;
}
