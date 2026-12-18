package com.openloom.core.service.impl.mcp;

import com.openloom.core.domain.dyapi.DyApiParam;
import com.openloom.core.domain.dyapi.DyApiParamTypeEnum;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 工具入参 schema 生成测试：动态接口入参定义 → tools/list 的 inputSchema。
 *
 * <p>模型完全依赖这份 schema 决定调用参数，类型映射、必填清单、默认值/枚举/示例与对象子结构
 * 任何一处偏差都会表现为"模型传错参数"或"调用被 -32602 拒绝"，因此这些语义必须在不连库的情况下钉死。</p>
 */
class McpSchemaBuilderTest {

    private static DyApiParam param(String name, DyApiParamTypeEnum type, boolean required) {
        var param = new DyApiParam();
        param.setName(name);
        param.setType(type);
        param.setRequired(required);
        return param;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(Map<String, Object> schema) {
        return (Map<String, Object>) schema.get("properties");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> property(Map<String, Object> schema, String name) {
        return (Map<String, Object>) properties(schema).get(name);
    }

    @Test
    void emptyParamsGiveObjectSchemaWithoutRequired() {
        var schema = McpSchemaBuilder.build(null);
        assertEquals("object", schema.get("type"));
        assertTrue(properties(schema).isEmpty(), "无入参时 properties 应为空对象");
        assertFalse(schema.containsKey("required"), "无必填参数时不应出现 required");
    }

    @Test
    void scalarTypesMapToJsonSchemaTypes() {
        var schema = McpSchemaBuilder.build(List.of(
                param("a", DyApiParamTypeEnum.STRING, false),
                param("b", DyApiParamTypeEnum.INTEGER, false),
                param("c", DyApiParamTypeEnum.NUMBER, false),
                param("d", DyApiParamTypeEnum.BOOLEAN, false),
                param("e", DyApiParamTypeEnum.OBJECT, false),
                param("f", DyApiParamTypeEnum.ARRAY, false)));
        assertEquals("string", property(schema, "a").get("type"));
        assertEquals("integer", property(schema, "b").get("type"));
        assertEquals("number", property(schema, "c").get("type"));
        assertEquals("boolean", property(schema, "d").get("type"));
        assertEquals("object", property(schema, "e").get("type"));
        assertEquals("array", property(schema, "f").get("type"));
    }

    @Test
    void missingTypeFallsBackToString() {
        var param = new DyApiParam();
        param.setName("keyword");
        var schema = McpSchemaBuilder.build(List.of(param));
        assertEquals("string", property(schema, "keyword").get("type"));
    }

    @Test
    void requiredOnlyCollectsRequiredNames() {
        var schema = McpSchemaBuilder.build(List.of(
                param("pageNum", DyApiParamTypeEnum.INTEGER, true),
                param("keyword", DyApiParamTypeEnum.STRING, false),
                param("orderBy", DyApiParamTypeEnum.STRING, true)));
        @SuppressWarnings("unchecked")
        var required = (List<String>) schema.get("required");
        assertEquals(List.of("pageNum", "orderBy"), required);
    }

    @Test
    void enumsDefaultAndExampleAreCarried() {
        var param = param("status", DyApiParamTypeEnum.STRING, false);
        param.setDescription("订单状态");
        param.setEnums(List.<Object>of("PAID", "VOID"));
        param.setDefaultValue("PAID");
        param.setExample("VOID");
        var property = property(McpSchemaBuilder.build(List.of(param)), "status");
        assertEquals("订单状态", property.get("description"));
        assertEquals(List.of("PAID", "VOID"), property.get("enum"));
        assertEquals("PAID", property.get("default"));
        assertEquals(List.of("VOID"), property.get("examples"));
    }

    @Test
    void objectSubSchemaIsMergedIntoProperty() {
        var param = param("filter", DyApiParamTypeEnum.OBJECT, false);
        param.setSchema("{\"properties\":{\"tenantId\":{\"type\":\"string\"}},\"required\":[\"tenantId\"]}");
        var property = property(McpSchemaBuilder.build(List.of(param)), "filter");
        assertEquals("object", property.get("type"));
        assertTrue(property.containsKey("properties"), "子结构 properties 应合并进属性 schema");
        @SuppressWarnings("unchecked")
        var subProperties = (Map<String, Object>) property.get("properties");
        assertTrue(subProperties.containsKey("tenantId"));
    }

    @Test
    void arrayWithoutSubSchemaGetsEmptyItems() {
        var property = property(McpSchemaBuilder.build(List.of(param("ids", DyApiParamTypeEnum.ARRAY, false))), "ids");
        assertEquals("array", property.get("type"));
        assertEquals(Map.of(), property.get("items"));
    }

    @Test
    void invalidSubSchemaIsIgnored() {
        var param = param("filter", DyApiParamTypeEnum.OBJECT, false);
        param.setSchema("not-json");
        var property = property(McpSchemaBuilder.build(List.of(param)), "filter");
        assertEquals("object", property.get("type"));
        assertFalse(property.containsKey("properties"), "非法子结构应被忽略，不影响工具可用性");
    }

    @Test
    void blankNameParamsAreSkipped() {
        var blank = param("", DyApiParamTypeEnum.STRING, true);
        var named = param("ok", DyApiParamTypeEnum.STRING, true);
        var schema = McpSchemaBuilder.build(java.util.Arrays.asList(blank, null, named));
        assertEquals(1, properties(schema).size());
        assertTrue(properties(schema).containsKey("ok"));
    }
}