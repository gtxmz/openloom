package com.openloom.core.service.mcp;

import com.openloom.core.domain.mcp.McpSessionInfo;
import org.jspecify.annotations.Nullable;

/**
 * MCP 在线会话查询：供日志等下游按会话标识补全客户端信息
 */
public interface IMcpSessionService {
    /**
     * 读取会话
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     * @return 会话信息，不存在时返回 null
     */
    @Nullable
    McpSessionInfo get(String serverKey, @Nullable String sessionId);
}
