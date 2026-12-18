package com.openloom.core.service.ai;

import com.openloom.core.domain.ai.AiProxyRequestDTO;
import org.noear.solon.web.sse.SseEmitter;

/**
 * AI模型代理服务（OpenAI兼容流式转发，支持工具调用）
 */
public interface IAiProxyService {
    /**
     * 发起流式代理请求
     *
     * @param dto 代理请求（模型ID、消息、工具定义）
     * @return SSE事件发送器
     */
    SseEmitter stream(AiProxyRequestDTO dto);
}
