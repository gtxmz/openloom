package com.openloom.core.service.mcp;

import com.openloom.core.domain.mcp.SysMcpCallLogEntity;

/**
 * MCP 工具调用日志
 */
public interface IMcpCallLogService {
    /**
     * 写一条调用日志（失败静默：日志不反噬调用主流程）
     *
     * @param log 日志实体
     */
    void add(SysMcpCallLogEntity log);
}