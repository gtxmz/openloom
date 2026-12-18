package com.openloom.core.service.log;

import org.noear.solon.core.handle.Context;

import java.io.IOException;

/**
 * 节点侧进程日志导出服务：签发/校验内部一次性令牌并按日期范围流式输出有序日志事件
 */
public interface ILogFileExportNodeService {
    /**
     * 签发一次性拉流令牌
     *
     * @param taskId 任务ID
     * @param nodeId 目标节点ID
     * @param ip     协调节点来源IP
     * @return 随机令牌
     */
    String issueToken(Long taskId, String nodeId, String ip);

    /**
     * 消费令牌并校验后，流式输出本节点在日期范围内按时间排序的明文事件流
     *
     * @param token    一次性令牌
     * @param dateFrom 起始日期（yyyy-MM-dd）
     * @param dateTo   结束日期（yyyy-MM-dd）
     * @param ctx      http上下文
     * @throws IOException 写响应失败
     */
    void stream(String token, String dateFrom, String dateTo, Context ctx) throws IOException;
}
