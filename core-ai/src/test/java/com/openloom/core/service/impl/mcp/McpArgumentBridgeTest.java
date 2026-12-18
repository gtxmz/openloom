package com.openloom.core.service.impl.mcp;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiParam;
import com.openloom.core.domain.dyapi.DyApiParamLocationEnum;
import com.openloom.core.domain.dyapi.DyApiParamTypeEnum;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 工具参数桥测试：tools/call 的 arguments → 三类执行器的 query / body / header。
 *
 * <p>参数桥错了的表现是"调用成功但结果不对"：标量参数没进 query 会退化成全量查询，
 * 写操作 body 缺失会写空行，HEADER 参数漏掉会让下游鉴权失败。前置校验（必填/类型/枚举）
 * 决定协议层是否返回 -32602，必须与保存期校验同口径。</p>
 */
class McpArgumentBridgeTest {

    private static DyApiParam param(String name, DyApiParamTypeEnum type, DyApiParamLocationEnum location, boolean required) {
        var param = new DyApiParam();
        param.setName(name);
        param.setType(type);
        param.setLocation(location);
        param.setRequired(required);
        return param;
    }

    private static SysDyApiDTO dto(DyApiTypeEnum apiType, DyApiCrudEnum crudType, List<DyApiParam> params) {
        var dto = new SysDyApiDTO();
        dto.setApiType(apiType);
        dto.setCrudType(crudType);
        dto.setParams(params);
        return dto;
    }

    // ===================== 前置校验 =====================

    @Test
    void missingRequiredParamIsRejected() {
        var error = assertThrows(ArgumentException.class,
                () -> McpArgumentBridge.validate(List.of(param("id", DyApiParamTypeEnum.INTEGER, null, true)), Map.of()));
        assertTrue(error.getMessage().contains("id"));
    }

    @Test
    void missingOptionalParamIsFine() {
        McpArgumentBridge.validate(List.of(param("keyword", DyApiParamTypeEnum.STRING, null, false)), Map.of());
    }

    @Test
    void integerAcceptsNumberAndDigitStringRejectsOthers() {
        var params = List.of(param("pageNum", DyApiParamTypeEnum.INTEGER, null, true));
        McpArgumentBridge.validate(params, Map.of("pageNum", 1));
        McpArgumentBridge.validate(params, Map.of("pageNum", "2"));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("pageNum", "abc")));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("pageNum", 1.5)));
    }

    @Test
    void booleanAcceptsStringForm() {
        var params = List.of(param("enabled", DyApiParamTypeEnum.BOOLEAN, null, true));
        McpArgumentBridge.validate(params, Map.of("enabled", true));
        McpArgumentBridge.validate(params, Map.of("enabled", "TRUE"));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("enabled", "yes")));
    }

    @Test
    void complexTypesRequireMatchingStructures() {
        var params = List.of(
                param("filter", DyApiParamTypeEnum.OBJECT, null, true),
                param("ids", DyApiParamTypeEnum.ARRAY, null, true));
        McpArgumentBridge.validate(params, Map.of("filter", Map.of(), "ids", List.of()));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("filter", "x", "ids", List.of())));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("filter", Map.of(), "ids", "x")));
    }

    @Test
    void enumsAreComparedLoosely() {
        var status = param("status", DyApiParamTypeEnum.INTEGER, null, true);
        status.setEnums(List.<Object>of(1, 2));
        var params = List.of(status);
        McpArgumentBridge.validate(params, Map.of("status", 1));
        McpArgumentBridge.validate(params, Map.of("status", "2"));
        assertThrows(ArgumentException.class, () -> McpArgumentBridge.validate(params, Map.of("status", 3)));
    }

    // ===================== 表绑定转换 =====================

    @Test
    void tableListPutsScalarsIntoQueryAndSkipsStructures() {
        var args = new LinkedHashMap<String, Object>();
        args.put("keyword", "order");
        args.put("enabled", true);
        args.put("filter", Map.of("a", 1));
        var execution = McpArgumentBridge.toExecution(dto(DyApiTypeEnum.TABLE, DyApiCrudEnum.LIST, null), args, null);
        assertEquals("order", execution.query().get("keyword"));
        assertEquals("true", execution.query().get("enabled"), "布尔应转小写文本");
        assertFalse(execution.query().containsKey("filter"), "结构值不应成为查询条件");
        assertNull(execution.body(), "列表查询不应带 body");
    }

    @Test
    void tableListClampsPageSizeByMaxRows() {
        var dto = dto(DyApiTypeEnum.TABLE, DyApiCrudEnum.LIST, null);
        var fromDefault = McpArgumentBridge.toExecution(dto, Map.of(), 50);
        assertEquals("50", fromDefault.query().get("pageSize"), "未传分页时应补工具上限");

        var fromLarger = McpArgumentBridge.toExecution(dto, Map.of("pageSize", "500"), 50);
        assertEquals("50", fromLarger.query().get("pageSize"), "超过上限应被收窄");

        var fromSmaller = McpArgumentBridge.toExecution(dto, Map.of("pageSize", "10"), 50);
        assertEquals("10", fromSmaller.query().get("pageSize"), "小于上限应保留调用方值");
    }

    @Test
    void tableWriteCarriesArgumentsAsBody() {
        var dto = dto(DyApiTypeEnum.TABLE, DyApiCrudEnum.ADD, null);
        var args = new LinkedHashMap<String, Object>();
        args.put("name", "A");
        args.put("qty", 3);
        var execution = McpArgumentBridge.toExecution(dto, args, null);
        assertEquals("A", execution.query().get("name"));
        Map<?, ?> body = JsonUtils.deserialize(execution.body(), Map.class);
        assertEquals("A", body.get("name"));
        assertEquals(3, body.get("qty"));
    }

    @Test
    void tableDetailHasNoBody() {
        var execution = McpArgumentBridge.toExecution(
                dto(DyApiTypeEnum.TABLE, DyApiCrudEnum.DETAIL, null), Map.of("id", 9), null);
        assertEquals("9", execution.query().get("id"));
        assertNull(execution.body());
    }

    // ===================== 手写SQL转换 =====================

    @Test
    void sqlRoutesHeaderParamsAndKeepsBodyJson() {
        var params = List.of(
                param("tenant", DyApiParamTypeEnum.STRING, DyApiParamLocationEnum.HEADER, true),
                param("keyword", DyApiParamTypeEnum.STRING, DyApiParamLocationEnum.QUERY, false));
        var args = new LinkedHashMap<String, Object>();
        args.put("tenant", "T01");
        args.put("keyword", "order");
        args.put("pageNum", 1);
        var execution = McpArgumentBridge.toExecution(dto(DyApiTypeEnum.SQL, null, params), args, null);
        assertEquals("T01", execution.header().get("tenant"));
        assertFalse(execution.header().containsKey("keyword"), "非 HEADER 参数不应进请求头");
        assertEquals("T01", execution.query().get("tenant"), "参数同时保留在 query 供模板使用");
        assertEquals("1", execution.query().get("pageNum"));
        Map<?, ?> body = JsonUtils.deserialize(execution.body(), Map.class);
        assertEquals("order", body.get("keyword"));
    }

    @Test
    void sqlWithoutArgumentsHasNullBody() {
        var execution = McpArgumentBridge.toExecution(dto(DyApiTypeEnum.SQL, null, null), Map.of(), null);
        assertNull(execution.body());
        assertTrue(execution.query().isEmpty());
        assertTrue(execution.header().isEmpty());
    }

    // ===================== 脚本转换 =====================

    @Test
    void scriptCarriesArgumentsAsJsonBody() {
        var args = new LinkedHashMap<String, Object>();
        args.put("name", "A");
        var execution = McpArgumentBridge.toExecution(dto(DyApiTypeEnum.SCRIPT, null, null), args, null);
        assertTrue(execution.query().isEmpty(), "脚本接口不拆分 query");
        Map<?, ?> body = JsonUtils.deserialize(execution.body(), Map.class);
        assertEquals("A", body.get("name"));
    }

    // ===================== 值字符串化 =====================

    @Test
    void stringValueNormalizesBooleanAndDecimal() {
        assertEquals("true", McpArgumentBridge.stringValue(Boolean.TRUE));
        assertEquals("false", McpArgumentBridge.stringValue(Boolean.FALSE));
        assertEquals("1.50", McpArgumentBridge.stringValue(new BigDecimal("1.50")), "BigDecimal 不应输出科学计数法");
        assertEquals("7", McpArgumentBridge.stringValue(7));
    }
}