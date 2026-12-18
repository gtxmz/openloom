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
import com.openloom.core.domain.flow.proxy.SysBizDataChangeLogEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据变更记录（流程内修改业务数据的字段级审计，首次提交不记录；
 * 变更人=createBy、变更时间=createTime、变更IP=createIp，脚本节点无登录态时 createBy 为空表示系统自动）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_change_log", comment = "业务数据变更记录")
@TableIndex(name = "idx_bdcl_model_data", fields = {"modelId", "dataId", "id"}, comment = "按模型+数据行检索变更日志的主查询路径")
@EasyAlias("bizDataChangeLog")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataChangeLogEntity extends Entity implements ProxyEntityAvailable<SysBizDataChangeLogEntity, SysBizDataChangeLogEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务数据ID")
    private Long dataId;

    /**
     * 本次写入完成后数据行的版本号。
     * <p>并发合并判定靠它检索「基线版本之后变化了哪些字段」：提交携带的基线版本落后于当前版本时，
     * 查 version &gt; 基线 的日志即可还原期间的变化字段集合，与本次提交意图求交集决定放行还是报冲突。
     * 不用创建时间做检索键是因为前端读取表单的时刻并不落库，时间比较无从对齐。</p>
     */
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "变更后数据行版本号")
    private Long version;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "变更明细JSON（fields=主表字段级diff数组，subs=子表整体diff数组）")
    private String diff;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "产生变更的流程实例ID（直改等无实例来源为空）")
    private Long instanceId;
}
