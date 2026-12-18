package com.openloom.core.service.mcp;

/**
 * MCP 协议错误码（JSON-RPC 2.0 标准码 + MCP 服务自定义码）
 */
public final class McpErrors {
    /**
     * 请求体无法解析为 JSON
     */
    public static final int PARSE_ERROR = -32700;
    /**
     * 请求结构不合法（非法 JSON-RPC 报文）
     */
    public static final int INVALID_REQUEST = -32600;
    /**
     * 方法不存在
     */
    public static final int METHOD_NOT_FOUND = -32601;
    /**
     * 参数校验失败
     */
    public static final int INVALID_PARAMS = -32602;
    /**
     * 服务内部错误
     */
    public static final int INTERNAL_ERROR = -32603;
    /**
     * 未授权：缺少密钥、密钥无效/停用/过期、未绑定该服务
     */
    public static final int UNAUTHORIZED = -32001;
    /**
     * MCP 服务不存在或已停用
     */
    public static final int SERVER_UNAVAILABLE = -32002;
    /**
     * 工具不存在，或绑定的动态接口未发布/已停用
     */
    public static final int TOOL_NOT_FOUND = -32003;
    /**
     * 权限拒绝：缺少接口权限点，或只读工具被要求执行写操作
     */
    public static final int FORBIDDEN = -32004;
    /**
     * 执行超时
     */
    public static final int TIMEOUT = -32005;
    /**
     * 结果超过大小上限
     */
    public static final int RESULT_TOO_LARGE = -32006;

    private McpErrors() {
    }
}