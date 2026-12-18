package com.openloom.core.service.impl.mcp;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dyapi.DyApiParam;
import com.openloom.core.domain.dyapi.DyApiParamTypeEnum;
import lombok.extern.slf4j.XSlf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具入参 schema 生成：动态接口的入参定义 → JSON Schema（properties + required）
 * <p>OBJECT/ARRAY 的子结构取自参数定义的 schema 字段（JSON Schema 片段），解析失败时退化为空结构，
 * 由调用参数校验兜底，不影响工具可用性</p>
 */
@XSlf4j
public final class McpSchemaBuilder {

    private McpSchemaBuilder() {
    }

    /**
     * 生成工具入参 schema
     *
     * @param params 入参定义，可为空
     * @return JSON Schema（type=object；无入参时 properties 为空对象）
     */
    public static Map<String, Object> build(List<DyApiParam> params) {
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();
        if (params != null) {
            for (var param : params) {
                if (param == null || StringUtils.isEmpty(param.getName())) {
                    continue;
                }
                properties.put(param.getName(), toProperty(param));
                if (Boolean.TRUE.equals(param.getRequired())) {
                    required.add(param.getName());
                }
            }
        }
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    /**
     * 单个参数转 JSON Schema 属性
     *
     * @param param 参数定义
     * @return 属性 schema
     */
    private static Map<String, Object> toProperty(DyApiParam param) {
        var property = new LinkedHashMap<String, Object>();
        var type = param.getType() == null ? DyApiParamTypeEnum.STRING : param.getType();
        property.put("type", jsonType(type));
        if (StringUtils.isNotEmpty(param.getDescription())) {
            property.put("description", param.getDescription());
        }
        if (param.getEnums() != null && !param.getEnums().isEmpty()) {
            property.put("enum", param.getEnums());
        }
        if (param.getDefaultValue() != null) {
            property.put("default", param.getDefaultValue());
        }
        if (param.getExample() != null) {
            property.put("examples", List.of(param.getExample()));
        }
        mergeSubSchema(property, param);
        return property;
    }

    /**
     * 合并 OBJECT/ARRAY 的子结构片段（片段内 properties/items 与框架生成字段冲突时保留片段）
     *
     * @param property 属性 schema
     * @param param    参数定义
     */
    private static void mergeSubSchema(Map<String, Object> property, DyApiParam param) {
        if (param.getType() != DyApiParamTypeEnum.OBJECT && param.getType() != DyApiParamTypeEnum.ARRAY) {
            return;
        }
        if (StringUtils.isEmpty(param.getSchema())) {
            if (param.getType() == DyApiParamTypeEnum.ARRAY) {
                property.put("items", Map.of());
            }
            return;
        }
        Map<String, Object> sub;
        try {
            sub = JsonUtils.deserialize(param.getSchema(), Map.class);
        } catch (Exception e) {
            log.warn("[mcp]参数[{}]子结构不是合法JSON Schema，已忽略: {}", param.getName(), e.getMessage());
            return;
        }
        if (sub != null) {
            property.putAll(sub);
        }
    }

    /**
     * 参数类型映射为 JSON Schema 类型
     *
     * @param type 参数类型
     * @return JSON Schema type 值
     */
    private static String jsonType(DyApiParamTypeEnum type) {
        return switch (type) {
            case STRING -> "string";
            case INTEGER -> "integer";
            case NUMBER -> "number";
            case BOOLEAN -> "boolean";
            case OBJECT -> "object";
            case ARRAY -> "array";
        };
    }
}