package com.openloom.core.domain.mcp;

/**
 * MCP 工具调用方信息（调用日志与审计使用）
 *
 * @param keyId     MCP 密钥ID（平台内 AI 调用为空）
 * @param userId    密钥归属用户ID（平台内 AI 调用为当前登录用户）
 * @param ip        调用方IP
 * @param traceId   调用链路标识
 * @param sessionId 会话标识（请求头 Mcp-Session-Id 或 SSE 的 sessionId，可能为空）
 * @param transport 传输方式：streamable-http / sse，可能为空
 */
public record McpCaller(Long keyId, Long userId, String ip, String traceId, String sessionId, String transport) {

    /**
     * 仅携带身份信息的调用方（未关联会话）
     */
    public McpCaller(Long keyId, Long userId, String ip, String traceId) {
        this(keyId, userId, ip, traceId, null, null);
    }

    /**
     * 附加会话信息
     *
     * @param sessionId 会话标识
     * @param transport 传输方式
     * @return 新的调用方信息
     */
    public McpCaller withSession(String sessionId, String transport) {
        return new McpCaller(keyId, userId, ip, traceId, sessionId, transport);
    }
}
