package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizPrintTemplateRefEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务打印模板绑定关系实体
 * <p>记录打印模板与视图/节点/流程/菜单等场景的绑定关系，
 * 运行时按 refType + refId 查询绑定的模板列表。</p>
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_print_template_ref", comment = "业务打印模板绑定关系表")
@TableIndex(name = "idx_bptr_template", fields = {"templateId"}, comment = "按模板检索绑定关系")
@TableIndex(name = "idx_bptr_lookup", fields = {"refType", "refId"}, comment = "按场景反查绑定模板")
@EasyAlias("bizPrintTemplateRef")
@EntityFileProxy
@FieldNameConstants
public class SysBizPrintTemplateRefEntity extends Entity implements ProxyEntityAvailable<SysBizPrintTemplateRefEntity, SysBizPrintTemplateRefEntityProxy> {
    /**
     * 打印模板ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "打印模板ID")
    private Long templateId;
    /**
     * 绑定类型：VIEW/NODE/FLOW/MENU
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "绑定类型：VIEW/NODE/FLOW/MENU")
    private String refType;
    /**
     * 绑定目标ID（视图ID/节点ID/流程ID/菜单ID）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "绑定目标ID")
    private String refId;
    /**
     * 触发上下文标识（如按钮action名、菜单路径等，可空）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "触发上下文标识")
    private String context;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;

    /**
     * 绑定类型常量：视图
     */
    public static final String REF_TYPE_VIEW = "VIEW";
    /**
     * 绑定类型常量：流程节点
     */
    public static final String REF_TYPE_NODE = "NODE";
    /**
     * 绑定类型常量：工作流
     */
    public static final String REF_TYPE_FLOW = "FLOW";
    /**
     * 绑定类型常量：菜单
     */
    public static final String REF_TYPE_MENU = "MENU";
}
