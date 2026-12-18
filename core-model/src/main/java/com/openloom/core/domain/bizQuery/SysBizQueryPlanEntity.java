package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryPlanEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务查询方案：按模型 + 读场景保存取数方式、脚本绑定与能力声明。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_query_plan", comment = "业务查询方案表")
@TableIndex(name = "idx_bqp_model_scene", fields = {"modelId", "scene"}, comment = "按模型+读场景检索方案")
@TableIndex(name = "idx_bqp_script", fields = {"scriptId"}, comment = "按脚本反查绑定方案")
@EasyAlias("bizQueryPlan")
@EntityFileProxy
@FieldNameConstants
public class SysBizQueryPlanEntity extends Entity implements ProxyEntityAvailable<SysBizQueryPlanEntity, SysBizQueryPlanEntityProxy> {
    /**
     * 数据模型ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID")
    private Long modelId;
    /**
     * 读场景：LIST/BY_IDS/LOOKUP/AGGREGATE
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "读场景：LIST/BY_IDS/LOOKUP/AGGREGATE")
    private String scene;
    /**
     * 方案名称（同模型同场景唯一）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "方案名称（同模型同场景唯一）")
    private String name;
    /**
     * 查询方式：MODEL/SCRIPT/HOOK
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "查询方式：MODEL/SCRIPT/HOOK")
    private String mode;
    /**
     * 绑定的查询脚本ID（仅已发布）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "绑定的查询脚本ID（仅已发布）")
    private Long scriptId;
    /**
     * 查询前钩子脚本ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "查询前钩子脚本ID")
    private Long beforeHookId;
    /**
     * 查询后钩子脚本ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "查询后钩子脚本ID")
    private Long afterHookId;
    /**
     * 分页策略：SERVER/MEMORY
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "分页策略：SERVER/MEMORY")
    private String pagingMode;
    /**
     * 内存分页最大行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "内存分页最大行数")
    private Integer maxRows;
    /**
     * 导出列JSON（列表场景：导出字段键数组，空=全部可导出字段）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "导出列JSON（列表场景：导出字段键数组，空=全部可导出字段）")
    private String exportColumns;
    /**
     * 导出列单元格类型JSON（字段键 → IMAGE/FILE，空=全部按文本导出）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "导出列单元格类型JSON（字段键 → IMAGE/FILE，空=全部文本）")
    private String exportCellTypes;
    /**
     * 导出行数上限（空=平台默认上限）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "导出行数上限（空=平台默认上限）")
    private Integer exportMaxRows;
    /**
     * 选项数据格式：FLAT 平面/TREE 层级（仅 LOOKUP，空按 FLAT）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "选项数据格式：FLAT平面/TREE层级（空按FLAT）")
    private String optionFormat;
    /**
     * 选项加载方式：PAGED 分页/FULL 全量/LAZY 逐级（仅 LOOKUP，空按 PAGED）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "选项加载方式：PAGED分页/FULL全量/LAZY逐级（空按PAGED）")
    private String optionLoadMode;
    /**
     * 选项值字段（MODEL 方式，空按主键）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "选项值字段（MODEL 方式，空按主键）")
    private String optionValueField;
    /**
     * 选项父级字段（TREE+MODEL 必填）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "选项父级字段（TREE+MODEL 必填）")
    private String optionParentField;
    /**
     * 选择器显示字段（MODEL 方式：选项文本取该字段值）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "选择器显示字段（MODEL 方式）")
    private String labelField;
    /**
     * 选择器关键字搜索字段JSON（MODEL 方式：多字段 OR-LIKE）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "选择器关键字搜索字段JSON（MODEL 方式）")
    private String keywordFields;
    /**
     * 能力声明JSON：filter/sort/exactTotal/export/keyword
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "能力声明JSON：filter/sort/exactTotal/export/keyword")
    private String capabilities;
    /**
     * 查询参数定义JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "查询参数定义JSON")
    private String paramsDef;
    /**
     * 脚本可跨模型访问的模型编码清单JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "脚本可跨模型访问的模型编码清单JSON")
    private String allowedModels;
    /**
     * 排序号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序号")
    private Integer sort;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enabled;
}
