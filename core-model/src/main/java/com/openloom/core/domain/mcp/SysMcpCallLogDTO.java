package com.openloom.core.domain.mcp;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * MCP 工具调用日志 DTO（列表展示）
 */
@Data
public class SysMcpCallLogDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 服务键
     */
    private String serverKey;
    /**
     * 工具名（对外名称）
     */
    private String toolName;
    /**
     * 绑定的动态接口ID
     */
    private Long apiId;
    /**
     * 调用所用MCP密钥ID
     */
    private Long keyId;
    /**
     * 密钥归属用户ID
     */
    private Long userId;
    /**
     * 密钥归属用户展示名
     */
    private String user;
    /**
     * 调用链路标识
     */
    private String traceId;
    /**
     * 执行耗时（毫秒）
     */
    private Integer costMs;
    /**
     * 是否成功
     */
    private Boolean ok;
    /**
     * 失败错误码（JSON-RPC）
     */
    private Integer errorCode;
    /**
     * 返回行数（非列表结果为空）
     */
    private Integer rowCount;
    /**
     * 参数摘要（不落原文）
     */
    private String argsDigest;
    /**
     * 调用方IP
     */
    private String ip;
    /**
     * 会话标识
     */
    private String sessionId;
    /**
     * 客户端名称
     */
    private String clientName;
    /**
     * 客户端版本
     */
    private String clientVersion;
    /**
     * 失败消息
     */
    private String errorMessage;
    /**
     * 参数字节数
     */
    private Long argsSize;
    /**
     * 参数是否已转存为正文文件（详情点击加载全文）
     */
    private Boolean argsInPayload;
    /**
     * 调用时间
     */
    private LocalDateTime createTime;
}