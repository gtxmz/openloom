package com.openloom.core.service.mcp;

import lombok.Getter;

/**
 * MCP 调用异常：携带 JSON-RPC 错误码，由协议端点统一转为 error 报文。
 * <p>不继承业务异常体系，避免被全局过滤器包装成 ApiResult。</p>
 */
@Getter
public class McpException extends RuntimeException {
    /**
     * JSON-RPC 错误码
     * -- GETTER --
     *  获取错误码
     */
    private final int code;

    /**
     * 构造异常
     *
     * @param code    JSON-RPC 错误码
     * @param message 错误说明（可对外暴露，不得包含堆栈等内部信息）
     */
    public McpException(int code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 构造异常
     *
     * @param code    JSON-RPC 错误码
     * @param message 错误说明
     * @param cause   根因
     */
    public McpException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

}