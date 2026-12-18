package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 数据模型（或模型字段）被视图/工作流引用的查询结果
 * <p>供管理员改动表结构/字段前评估影响面：一行 = 一个引用了目标的视图或工作流，用 {@link #refKind} 区分</p>
 */
@Data
public class ModelRefViewDTO {
    /**
     * 引用来源类型：view视图 / workflow工作流 / calc字段计算
     * <p>下面的 viewId/viewName 在工作流行上复用来承载流程ID与流程名，viewCode/viewType 为 null；
     * calc 行改用 source* 字段承载引用方模型与字段，view* 全为 null。
     * 刻意不把这些字段改成可选或重命名：前端按 refKind 分区展示，两套字段名会让每个分区都多一层判空</p>
     */
    private String refKind;
    /**
     * 模块ID
     */
    private Long moduleId;
    /**
     * 模块名称
     */
    private String moduleName;
    /**
     * 业务ID
     */
    private Long businessId;
    /**
     * 业务名称
     */
    private String businessName;
    /**
     * 视图ID
     */
    private Long viewId;
    /**
     * 视图名称
     */
    private String viewName;
    /**
     * 视图编码
     */
    private String viewCode;
    /**
     * 视图类型：base_pc/base_mobile/base_all基础视图，pc/mobile/all普通视图
     */
    private String viewType;
    /**
     * 视图是否启用（停用的视图仍会列出，重新启用后同样受影响）
     */
    private Boolean viewEnable;
    /**
     * 引用方式
     * <p>视图：组件直接绑定 / 对象字段引用 / 同业务视图 / 字段ID精确绑定 / 字段名匹配；
     * 工作流：流程节点绑定字段 / 流程字段权限引用 / 流程表单字段引用 / 流程条件表达式（文本匹配）</p>
     */
    private String refType;
    /**
     * 命中明细，用于判断结论可信度：精确绑定可直接采信，按字段名匹配需人工复核
     */
    private String refDetail;
    /**
     * 命中的版本号升序（引用判定覆盖全部历史版本快照，同一引用者的多个版本聚在同一单元格）
     */
    private List<Integer> versions;
    /**
     * 是否命中工作流草稿（草稿可被编辑但未发布，没有版本号，单独标记；视图行恒为 null）
     */
    private Boolean draftHit;
    /**
     * 字段计算引用方模型ID（refKind=calc）
     */
    private Long sourceModelId;
    /**
     * 字段计算引用方模型名称（refKind=calc）
     */
    private String sourceModelName;
    /**
     * 字段计算引用方模型编码（refKind=calc）
     */
    private String sourceModelCode;
    /**
     * 字段计算引用方字段键（refKind=calc）
     */
    private String sourceFieldKey;
    /**
     * 字段计算引用方字段名称（refKind=calc）
     */
    private String sourceFieldName;
}
