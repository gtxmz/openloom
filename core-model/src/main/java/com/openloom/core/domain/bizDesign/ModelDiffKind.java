package com.openloom.core.domain.bizDesign;

/**
 * 数据模型结构差异类别（模型定义 vs 物理表/视图实际结构）
 * <p>category 供前端分组展示；是否计入「需要同步」红点由差异项自身的 affectsNeedSync 决定</p>
 */
public enum ModelDiffKind {
    /**
     * 物理表不存在
     */
    TABLE_MISSING("TABLE"),
    /**
     * 模型定义有、数据库缺少的列
     */
    MISSING_COLUMN("COLUMN"),
    /**
     * 数据库有、模型已删除的列
     */
    ORPHAN_COLUMN("COLUMN"),
    /**
     * 列类型/长度/精度不一致
     */
    COLUMN_TYPE_MISMATCH("COLUMN"),
    /**
     * 模型要求必填（NOT NULL），数据库列可空
     */
    COLUMN_NULLABLE_MISMATCH("COLUMN"),
    /**
     * 列类型无法自动比对
     */
    COLUMN_UNVERIFIABLE("COLUMN"),
    /**
     * 读不到表或视图的元数据
     */
    METADATA_UNREADABLE("TABLE"),
    /**
     * 配置的索引在数据库中缺失
     */
    INDEX_MISSING("INDEX"),
    /**
     * 索引定义与配置不一致
     */
    INDEX_MISMATCH("INDEX"),
    /**
     * 数据库中存在配置外的索引
     */
    INDEX_EXTRA("INDEX"),
    /**
     * 读不到数据库索引清单，SQL 未经核对
     */
    INDEX_UNVERIFIED("INDEX"),
    /**
     * 索引配置本身不合法（引用不存在/不可索引的列等）
     */
    INDEX_CONFIG_INVALID("INDEX"),
    /**
     * 视图不存在
     */
    VIEW_MISSING("VIEW"),
    /**
     * 视图定义与上次同步生效文本不一致
     */
    VIEW_DEFINITION_DRIFT("VIEW"),
    /**
     * 视图有列、字段行缺失（同步会补齐字段行）
     */
    VIEW_COLUMN_MISSING("VIEW"),
    /**
     * 字段行存在、视图无此列（同步会删除字段行）
     */
    VIEW_FIELD_MISSING("VIEW");

    /**
     * 前端分组标识（COLUMN/INDEX/VIEW/TABLE）
     */
    private final String category;

    ModelDiffKind(String category) {
        this.category = category;
    }

    /**
     * 前端分组标识
     *
     * @return 分组标识
     */
    public String category() {
        return category;
    }
}
