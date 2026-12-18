package com.openloom.common.sql;

/**
 * SQL 语句类型常量（{@link SqlClassifier} 的分类结果，供数据库客户端、动态接口等共用）
 */
public final class SqlStmtType {

    /**
     * 语句类型：查询
     */
    public static final String SELECT = "SELECT";
    /**
     * 语句类型：插入
     */
    public static final String INSERT = "INSERT";
    /**
     * 语句类型：更新
     */
    public static final String UPDATE = "UPDATE";
    /**
     * 语句类型：删除
     */
    public static final String DELETE = "DELETE";
    /**
     * 语句类型：结构变更
     */
    public static final String DDL = "DDL";
    /**
     * 语句类型：其他写操作（如 CALL/GRANT）
     */
    public static final String OTHER = "OTHER";
    /**
     * 语句类型：批次内多种类型混合（仅打包父任务使用）
     */
    public static final String MIXED = "MIXED";
    /**
     * 语句类型：数据导入（审批内容只有注释，执行时读取附件）
     */
    public static final String IMPORT = "IMPORT";

    private SqlStmtType() {
    }
}