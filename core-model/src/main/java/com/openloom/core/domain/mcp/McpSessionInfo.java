package com.openloom.core.domain.mcp;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * MCP 在线会话：客户端 initialize 后登记，每次请求续期，超时自动消失。
 * <p>语义为「最近活跃」而非 TCP 连接数；keyName、maskedKey、user 仅列表展示时填充，不入缓存</p>
 */
@Data
public class McpSessionInfo {
    /**
     * 会话标识（Mcp-Session-Id）
     */
    private String sessionId;
    /**
     * 服务键
     */
    private String serverKey;
    /**
     * 传输方式：streamable-http / sse
     */
    private String transport;
    /**
     * 客户端声明的 MCP 协议版本
     */
    private String protocolVersion;
    /**
     * 调用所用MCP密钥ID
     */
    private Long keyId;
    /**
     * 归属用户ID
     */
    private Long userId;
    /**
     * 客户端名称（initialize 的 clientInfo.name）
     */
    private String clientName;
    /**
     * 客户端版本（initialize 的 clientInfo.version）
     */
    private String clientVersion;
    /**
     * 调用方IP
     */
    private String ip;
    /**
     * 首次活跃时间
     */
    private LocalDateTime firstActive;
    /**
     * 最近活跃时间
     */
    private LocalDateTime lastActive;
    /**
     * 是否持有活跃的 SSE 推送长连接（断开即移除会话）
     */
    private Boolean connected;
    /**
     * 会话归属节点ID：旧版 HTTP+SSE 的推送连接在本节点，message 请求被转发到该节点执行
     */
    private String nodeId;
    /**
     * 密钥名称（展示用）
     */
    private String keyName;
    /**
     * 密钥掩码（展示用）
     */
    private String maskedKey;
    /**
     * 归属用户展示名（展示用，账号(姓名)）
     */
    private String user;
}
