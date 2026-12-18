package com.openloom.core.domain.dypage;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dypage.proxy.SysDynamicPageVersionEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 动态页面版本表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_page_version", comment = "动态页面版本表")
@TableIndex(name = "uk_dpv_page_version", fields = {"pageId", "version"}, unique = true, comment = "同页面下版本号唯一")
@TableIndex(name = "idx_dpv_page", fields = {"pageId"}, comment = "按动态页面检索版本历史")
@EasyAlias("dpv")
@EntityFileProxy
@FieldNameConstants
public class SysDynamicPageVersionEntity extends Entity implements ProxyEntityAvailable<SysDynamicPageVersionEntity, SysDynamicPageVersionEntityProxy> {
    /**
     * 所属动态页面ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属动态页面ID")
    private Long pageId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本的页面配置快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的页面配置快照")
    private String schema;
}
