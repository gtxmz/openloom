package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizQuery.proxy.SysBizExtSourceEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 外部只读数据源模型配置：模型数据不落平台库，仅供只读展示与引用。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_ext_source", comment = "外部只读数据源模型配置表")
@EasyAlias("bizExtSource")
@EntityFileProxy
@FieldNameConstants
public class SysBizExtSourceEntity extends Entity implements ProxyEntityAvailable<SysBizExtSourceEntity, SysBizExtSourceEntityProxy> {
    /**
     * 数据模型ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID")
    private Long modelId;
    /**
     * 动态数据源ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "动态数据源ID")
    private Long datasourceId;
    /**
     * 对象类型：TABLE/VIEW
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "对象类型：TABLE/VIEW")
    private String objectType;
    /**
     * 外部表或视图名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "外部表或视图名")
    private String objectName;
    /**
     * 附加参数JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "附加参数JSON")
    private String paramJson;
    /**
     * 租户隔离列（空=不追加租户条件）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "租户隔离列（空=不追加租户条件）")
    private String tenantColumn;
    /**
     * 是否只读（外部源恒为 true）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否只读（外部源恒为 true）")
    private Boolean readOnly;
}
