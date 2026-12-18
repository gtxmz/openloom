package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 数据模型索引定义（保存在模型元数据 sys_biz_data_model.indexes 中，同步到数据库时翻译为物理索引）
 * <p>建表时随表一并创建；表已存在时只比对差异并输出 SQL，由管理员评估后手工执行。</p>
 */
@Data
public class ModelIndex {
    /**
     * 索引名（同表内唯一，字母开头，仅字母/数字/下划线）
     */
    private String name;
    /**
     * 是否唯一索引
     */
    private Boolean unique;
    /**
     * 索引列（物理列名有序清单，顺序即索引列顺序）
     */
    private List<String> columns;
    /**
     * 用途说明（写入物理索引注释，建索引时随 DDL 一并生成）
     */
    private String description;
}
