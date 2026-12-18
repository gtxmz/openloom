package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizViewVersionEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_view_version", comment = "业务视图版本表")
@TableIndex(name = "uk_vver_view_version", fields = {"viewId", "version"}, unique = true, comment = "现库既有唯一索引照抄：同视图下版本号唯一")
@TableIndex(name = "idx_vver_view", fields = {"viewId"}, comment = "按视图检索版本历史")
@EasyAlias("bizViewVersion")
@EntityFileProxy
@FieldNameConstants
public class SysBizViewVersionEntity extends Entity implements ProxyEntityAvailable<SysBizViewVersionEntity, SysBizViewVersionEntityProxy> {
    /**
     * 所属视图ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属视图ID")
    private Long viewId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本视图Schema快照（基础视图存完整结构）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本视图Schema快照（基础视图存完整结构）")
    private String schema;
    /**
     * 该版本视图覆盖配置快照（普通视图）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本视图覆盖配置快照（普通视图）")
    private String overrides;
    /**
     * 版本说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "版本说明")
    private String description;
}
