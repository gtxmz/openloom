package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizPrintTemplateEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务打印模板实体
 * <p>打印模板作为业务的独立设计资源，与数据模型/视图/工作流/脚本同级。
 * 模板内容存储 Univer Workbook JSON，支持版本管理和场景绑定。</p>
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_print_template", comment = "业务打印模板表")
@TableIndex(name = "idx_bpt_business", fields = {"businessId"}, comment = "按业务检索打印模板")
@TableIndex(name = "idx_bpt_model", fields = {"modelId"}, comment = "按数据模型检索关联模板")
@EasyAlias("bizPrintTemplate")
@EntityFileProxy
@FieldNameConstants
public class SysBizPrintTemplateEntity extends Entity implements ProxyEntityAvailable<SysBizPrintTemplateEntity, SysBizPrintTemplateEntityProxy> {
    /**
     * 所属业务ID（可空，独立创建时为null）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID（可空，独立创建时为null）")
    private Long businessId;
    /**
     * 模板名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "模板名称")
    private String name;
    /**
     * 模板编码（业务内唯一，独立时全局唯一）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "模板编码")
    private String code;
    /**
     * 关联的主表数据模型ID（可空，独立时不绑定模型）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "关联的主表数据模型ID（可空）")
    private Long modelId;
    /**
     * 模板内容（Univer Workbook JSON）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "模板内容（Univer Workbook JSON）")
    private String template;
    /**
     * 纸张尺寸（A4/A5/B5/自定义）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "纸张尺寸（A4/A5/B5/自定义）")
    private String paperSize;
    /**
     * 纸张方向（portrait/landscape）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "纸张方向（portrait/landscape）")
    private String orientation;
    /**
     * 页边距配置（JSON：{top,right,bottom,left}，单位mm）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "页边距配置JSON")
    private String margins;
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
