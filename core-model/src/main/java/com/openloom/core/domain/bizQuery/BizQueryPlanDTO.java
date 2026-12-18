package com.openloom.core.domain.bizQuery;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 业务查询方案入参与回显：能力、参数、跨模型声明在实体中以 JSON 存储，对外以结构化列表暴露。
 */
@Data
public class BizQueryPlanDTO {
    /**
     * 主键，新增时为空
     */
    private Long id;
    /**
     * 数据模型ID
     */
    @NotNull(message = "数据模型ID不能为空")
    private Long modelId;
    /**
     * 读场景：LIST/BY_IDS/LOOKUP/AGGREGATE
     */
    @NotBlank(message = "读场景不能为空")
    private String scene;
    /**
     * 方案名称（同模型同场景唯一）
     */
    @NotBlank(message = "方案名称不能为空")
    private String name;
    /**
     * 查询方式：MODEL/SCRIPT/HOOK
     */
    @NotBlank(message = "查询方式不能为空")
    private String mode;
    /**
     * 绑定的查询脚本ID（脚本方式必填，仅已发布脚本）
     */
    private Long scriptId;
    /**
     * 查询前钩子脚本ID
     */
    private Long beforeHookId;
    /**
     * 查询后钩子脚本ID
     */
    private Long afterHookId;
    /**
     * 分页策略：SERVER/MEMORY
     */
    private String pagingMode;
    /**
     * 内存分页最大行数
     */
    private Integer maxRows;
    /**
     * 导出列（列表场景：导出字段键，空=全部可导出字段）
     */
    private List<String> exportColumns;
    /**
     * 导出列单元格类型（字段键 → IMAGE/FILE，文本列不出现；空=全部按文本导出）
     */
    private Map<String, BizExportCellType> exportCellTypes;
    /**
     * 导出行数上限（列表场景，空=平台默认上限）
     */
    private Integer exportMaxRows;
    /**
     * 选项数据格式：FLAT 平面/TREE 层级（仅 LOOKUP，空按 FLAT）
     */
    private String optionFormat;
    /**
     * 选项加载方式：PAGED 分页/FULL 全量/LAZY 逐级（仅 LOOKUP，空按 PAGED）
     */
    private String optionLoadMode;
    /**
     * 选项值字段（MODEL 方式，空按主键）
     */
    private String optionValueField;
    /**
     * 选项父级字段（TREE+MODEL 必填）
     */
    private String optionParentField;
    /**
     * 选择器显示字段（MODEL 方式必填：选项文本取该字段值）
     */
    private String labelField;
    /**
     * 选择器关键字搜索字段（MODEL 方式必填：多字段 OR-LIKE）
     */
    private List<String> keywordFields;
    /**
     * 能力声明：filter/sort/exactTotal/export/keyword
     */
    private List<String> capabilities;
    /**
     * 查询参数定义
     */
    private List<BizQueryParamDef> params;
    /**
     * 脚本可跨模型访问的模型编码清单
     */
    private List<String> allowedModels;
    /**
     * 排序号
     */
    private Integer sort;
    /**
     * 是否启用
     */
    private Boolean enabled;
}
