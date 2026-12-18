package com.openloom.core.domain.mcp;

/**
 * MCP 工具调用结果：成功为结果文本；失败不抛异常，携带 JSON-RPC 错误码供协议层与 AI 循环分别处理
 *
 * @param ok        是否执行成功
 * @param text      结果文本（成功为结果JSON，失败为错误说明）
 * @param rowCount  返回行数（列表结果才有，其余为空）
 * @param errorCode 失败错误码（{@link com.openloom.core.service.mcp.McpErrors}），成功为空
 */
public record McpToolCallResult(boolean ok, String text, Integer rowCount, Integer errorCode) {

    /**
     * 构造成功结果
     *
     * @param text     结果文本
     * @param rowCount 返回行数
     * @return 成功结果
     */
    public static McpToolCallResult success(String text, Integer rowCount) {
        return new McpToolCallResult(true, text, rowCount, null);
    }

    /**
     * 构造失败结果
     *
     * @param errorCode 错误码
     * @param text      错误说明
     * @return 失败结果
     */
    public static McpToolCallResult failure(int errorCode, String text) {
        return new McpToolCallResult(false, text, null, errorCode);
    }
}