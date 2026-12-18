package com.openloom.core.domain.dyapi;

/**
 * 动态接口入参的数据类型（同时用于 HTTP 调试与 MCP 工具 inputSchema）
 */
public enum DyApiParamTypeEnum {
    /**
     * 字符串
     */
    STRING,
    /**
     * 整数（JSON Schema 为 integer）
     */
    INTEGER,
    /**
     * 数字（JSON Schema 为 number，含小数）
     */
    NUMBER,
    /**
     * 布尔值
     */
    BOOLEAN,
    /**
     * 对象（子结构由 {@link DyApiParam#getSchema()} 描述）
     */
    OBJECT,
    /**
     * 数组（元素结构由 {@link DyApiParam#getSchema()} 描述）
     */
    ARRAY
}