package com.openloom.core.domain.dyapi;

/**
 * 动态接口类型
 */
public enum DyApiTypeEnum {
    /**
     * Java脚本（liquor 脚本引擎执行，历史存量口径）
     */
    SCRIPT,
    /**
     * 表绑定（选数据源+表，按 CRUD 操作类型自动生成增删改查）
     */
    TABLE,
    /**
     * 手写SQL（{{ SnEL表达式 }} 参数注入，JDBC 参数化执行）
     */
    SQL,
    /**
     * 数据处理流（画布编排节点，返回内容由「接口输出」节点定义）
     */
    DATA_FLOW
}
