package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizViewEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_view", comment = "业务视图表")
@TableIndex(name = "idx_biz_view_business", fields = {"businessId"}, comment = "按业务检索视图清单")
@TableIndex(name = "idx_bv_business_code", fields = {"businessId", "code"}, comment = "视图渲染热路径")
@EasyAlias("bizView")
@EntityFileProxy
@FieldNameConstants
public class SysBizViewEntity extends Entity implements ProxyEntityAvailable<SysBizViewEntity, SysBizViewEntityProxy> {
    /**
     * 所属业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID")
    private Long businessId;
    /**
     * 视图名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "视图名称")
    private String name;
    /**
     * 视图编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "视图编码")
    private String code;
    /**
     * 视图类型：base_pc/base_mobile/base_all基础视图，pc/mobile/all普通视图
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "视图类型：base_pc/base_mobile/base_all基础视图，pc/mobile/all普通视图")
    private String type;
    /**
     * 关联的基础视图ID（普通视图使用）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "关联的基础视图ID（普通视图使用）")
    private Long baseViewId;
    /**
     * 设计器Schema（JSON字符串，基础视图存完整结构）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "设计器Schema（JSON字符串，基础视图存完整结构）")
    private String schema;
    /**
     * 视图覆盖配置（JSON字符串，仅普通视图使用）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "视图覆盖配置（JSON字符串，仅普通视图使用）")
    private String overrides;
    /**
     * 描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "描述")
    private String description;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 当前生效版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前生效版本号")
    private Integer version;
    /**
     * 历史最大版本号（仅用于取号，不回退）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "历史最大版本号（仅用于取号，不回退）")
    private Integer maxVersion;
}
