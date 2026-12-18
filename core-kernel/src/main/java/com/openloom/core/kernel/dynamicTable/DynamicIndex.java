package com.openloom.core.kernel.dynamicTable;

import lombok.Getter;

import java.util.List;

/**
 * 动态表索引定义（与具体数据库无关，由 {@link DynamicDatabase} 按方言翻译为物理 DDL）
 */
@Getter
public class DynamicIndex {
    /**
     * 索引备注上限：同时覆盖 MySQL 索引注释 1024 字符与 Oracle 注释 4000 字节（按字符保守截断）
     */
    private static final int MAX_COMMENT_LENGTH = 1000;
    /**
     * 索引名（同表内唯一，字母开头，仅字母/数字/下划线）
     */
    private final String name;
    /**
     * 是否唯一索引
     */
    private final boolean unique;
    /**
     * 索引列名清单（有序，与 DDL 中列顺序一致）
     */
    private final List<String> columns;
    /**
     * 索引备注（写入物理索引注释，可为空；空白视为未声明）
     */
    private final String comment;

    private DynamicIndex(String name, boolean unique, List<String> columns, String comment) {
        this.name = name;
        this.unique = unique;
        this.columns = List.copyOf(columns);
        this.comment = normalizeComment(comment);
    }

    /**
     * 创建索引定义（不含索引备注）
     *
     * @param name    索引名
     * @param unique  是否唯一索引
     * @param columns 索引列名清单（有序）
     * @return 索引定义
     */
    public static DynamicIndex of(String name, boolean unique, List<String> columns) {
        return of(name, unique, columns, null);
    }

    /**
     * 创建索引定义
     *
     * @param name    索引名
     * @param unique  是否唯一索引
     * @param columns 索引列名清单（有序）
     * @param comment 索引备注（写入物理索引注释），可为空
     * @return 索引定义
     */
    public static DynamicIndex of(String name, boolean unique, List<String> columns, String comment) {
        return new DynamicIndex(name, unique, columns, comment);
    }

    /**
     * 备注规范化：空白视为未声明，超长按 {@link #MAX_COMMENT_LENGTH} 截断（避免长注释导致建索引语句整体失败）
     *
     * @param comment 原始备注
     * @return 规范化后的备注；无备注时返回 null
     */
    private static String normalizeComment(String comment) {
        if (comment == null) {
            return null;
        }
        var trimmed = comment.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > MAX_COMMENT_LENGTH ? trimmed.substring(0, MAX_COMMENT_LENGTH) : trimmed;
    }
}
