package com.openloom.core.service.mcp;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpToolCallResult;
import com.openloom.core.domain.mcp.McpToolViewDTO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JSON-RPC 分派与错误码测试：MCP 协议面对客户端的全部可见行为。
 *
 * <p>客户端把任何 HTTP 200 都当作"服务端听懂了我"，因此解析失败、非法请求、未知方法必须返回
 * 协议规定的错误码而不是吞掉或抛 500；tools 方法的成功/失败映射同样在此钉死
 * （不依赖容器与数据库，initialize 内部读取全局配置故不在此覆盖）。</p>
 */
class McpJsonRpcServiceTest {

    private static final McpCaller CALLER = new McpCaller(1L, 2L, "127.0.0.1", "test");

    private static McpJsonRpcService service(IMcpToolService toolService) {
        var service = new McpJsonRpcService();
        service.toolService = toolService;
        return service;
    }

    private static IMcpToolService fakeTools(List<McpToolViewDTO> tools, McpToolCallResult result) {
        return new IMcpToolService() {
            @Override
            public List<McpToolViewDTO> listTools(String serverKey, Long keyId) {
                return tools;
            }

            @Override
            public List<McpToolViewDTO> listAiTools() {
                return tools;
            }

            @Override
            public McpToolCallResult call(String serverKey, String toolName, Map<String, Object> arguments, McpCaller caller) {
                return result;
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String json) {
        assertNotNull(json, "应返回响应体");
        return JsonUtils.deserialize(json, Map.class);
    }

    private static int errorCode(String json) {
        @SuppressWarnings("unchecked")
        var error = (Map<String, Object>) parse(json).get("error");
        assertNotNull(error, "应返回 error 对象");
        return ((Number) error.get("code")).intValue();
    }

    // ===================== 解析与请求形态 =====================

    @Test
    void invalidJsonReturnsParseError() {
        var response = service(fakeTools(List.of(), null)).handle("s1", "not-json", CALLER);
        assertEquals(McpErrors.PARSE_ERROR, errorCode(response));
    }

    @Test
    void blankBodyReturnsInvalidRequest() {
        var response = service(fakeTools(List.of(), null)).handle("s1", "", CALLER);
        assertEquals(McpErrors.INVALID_REQUEST, errorCode(response));
    }

    @Test
    void emptyBatchReturnsInvalidRequest() {
        var response = service(fakeTools(List.of(), null)).handle("s1", "[]", CALLER);
        assertEquals(McpErrors.INVALID_REQUEST, errorCode(response));
    }

    @Test
    @SuppressWarnings("unchecked")
    void nonObjectBatchItemReturnsInvalidRequest() {
        var response = service(fakeTools(List.of(), null)).handle("s1", "[1]", CALLER);
        var list = (List<Map<String, Object>>) JsonUtils.deserialize(response);
        assertEquals(1, list.size(), "批量中的非法项应各回一条错误而不是整体丢弃");
        var error = (Map<String, Object>) list.get(0).get("error");
        assertEquals(McpErrors.INVALID_REQUEST, ((Number) error.get("code")).intValue());
    }

    @Test
    void missingMethodReturnsInvalidRequest() {
        var response = service(fakeTools(List.of(), null)).handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":7}", CALLER);
        assertEquals(McpErrors.INVALID_REQUEST, errorCode(response));
        assertEquals(7, ((Number) parse(response).get("id")).intValue(), "错误响应应回显请求 id");
    }

    @Test
    void unknownMethodReturnsMethodNotFound() {
        var response = service(fakeTools(List.of(), null))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}", CALLER);
        assertEquals(McpErrors.METHOD_NOT_FOUND, errorCode(response));
    }

    @Test
    void notificationsProduceNoResponse() {
        var toolService = fakeTools(List.of(), null);
        assertNull(service(toolService).handle("s1",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", CALLER));
        assertNull(service(toolService).handle("s1",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\"}", CALLER), "未识别的通知同样静默");
    }

    @Test
    void batchHandlesEachItemAndOmitsNotifications() {
        var response = service(fakeTools(List.of(), null)).handle("s1",
                "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                        + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}]", CALLER);
        var list = (List<?>) JsonUtils.deserialize(response);
        assertEquals(1, list.size(), "通知不应出现在批量响应中");
    }

    // ===================== ping 与 tools/list =====================

    @Test
    void pingReturnsEmptyResult() {
        var response = parse(service(fakeTools(List.of(), null))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}", CALLER));
        assertEquals("2.0", response.get("jsonrpc"));
        assertEquals(3, ((Number) response.get("id")).intValue());
        assertEquals(Map.of(), response.get("result"));
    }

    @Test
    void toolsListSerializesNameTitleAndDefaultSchema() {
        var view = new McpToolViewDTO();
        view.setName("list_orders");
        view.setTitle("订单列表");
        var response = parse(service(fakeTools(List.of(view), null))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/list\",\"params\":{}}", CALLER));
        @SuppressWarnings("unchecked")
        var result = (Map<String, Object>) response.get("result");
        @SuppressWarnings("unchecked")
        var tools = (List<Map<String, Object>>) result.get("tools");
        assertEquals(1, tools.size());
        assertEquals("list_orders", tools.get(0).get("name"));
        assertEquals("订单列表", tools.get(0).get("title"));
        assertEquals(Map.of("type", "object", "properties", Map.of()),
                tools.get(0).get("inputSchema"), "无 schema 时应给空对象结构而不是 null");
    }

    // ===================== tools/call =====================

    @Test
    void toolsCallWrapsSuccessIntoTextContent() {
        var response = parse(service(fakeTools(List.of(), McpToolCallResult.success("{\"total\":1}", 1)))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"list_orders\",\"arguments\":{\"pageNum\":1}}}", CALLER));
        @SuppressWarnings("unchecked")
        var result = (Map<String, Object>) response.get("result");
        assertEquals(false, result.get("isError"));
        @SuppressWarnings("unchecked")
        var content = (List<Map<String, Object>>) result.get("content");
        assertEquals("text", content.get(0).get("type"));
        assertEquals("{\"total\":1}", content.get(0).get("text"));
    }

    @Test
    void toolsCallFailureKeepsErrorCode() {
        var response = service(fakeTools(List.of(), McpToolCallResult.failure(McpErrors.FORBIDDEN, "只读工具拒绝写操作")))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"create_order\",\"arguments\":{}}}", CALLER);
        assertEquals(McpErrors.FORBIDDEN, errorCode(response));
    }

    @Test
    void toolsCallWithoutNameIsInvalidParams() {
        var response = service(fakeTools(List.of(), null))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{}}", CALLER);
        assertEquals(McpErrors.INVALID_PARAMS, errorCode(response));
    }

    @Test
    void toolsCallWithNonObjectArgumentsIsInvalidParams() {
        var response = service(fakeTools(List.of(), null))
                .handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"list_orders\",\"arguments\":\"x\"}}", CALLER);
        assertEquals(McpErrors.INVALID_PARAMS, errorCode(response));
    }

    @Test
    void toolsCallWithoutArgumentsDefaultsToEmptyMap() {
        var result = new McpToolCallResult(true, "ok", null, null);
        var service = service(fakeTools(List.of(), result));
        var response = parse(service.handle("s1", "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"list_orders\"}}", CALLER));
        @SuppressWarnings("unchecked")
        var callResult = (Map<String, Object>) response.get("result");
        assertTrue(callResult.containsKey("content"));
    }
}