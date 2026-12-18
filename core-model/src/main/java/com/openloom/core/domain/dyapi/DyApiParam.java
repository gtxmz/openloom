package com.openloom.core.domain.dyapi;

import lombok.Data;

import java.util.List;

/**
 * 动态接口入参定义（随草稿与版本快照保存；HTTP 调试面板与 MCP 工具 inputSchema 同源）
 * <p>与 {@link DyApiField}（响应字段）区分：本类描述调用方传入的参数，后者描述服务端返回的字段</p>
 */
@Data
public class DyApiParam {
    /**
     * 参数名（同一接口内唯一）
     */
    private String name;
    /**
     * 参数类型
     */
    private DyApiParamTypeEnum type;
    /**
     * 参数传递位置（空按 QUERY 处理）
     */
    private DyApiParamLocationEnum location;
    /**
     * 是否必填
     */
    private Boolean required;
    /**
     * 参数说明（写入 MCP 工具 inputSchema，供模型理解）
     */
    private String description;
    /**
     * 默认值（类型需与 {@link #type} 匹配）
     */
    private Object defaultValue;
    /**
     * 可选值清单（仅标量类型可用；写入 inputSchema 的 enum）
     */
    private List<Object> enums;
    /**
     * 示例值（调试面板预填用，不参与执行）
     */
    private Object example;
    /**
     * OBJECT/ARRAY 的子结构 JSON Schema 片段（合法 JSON 对象原文）
     */
    private String schema;
}