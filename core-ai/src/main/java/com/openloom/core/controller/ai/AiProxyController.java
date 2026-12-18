package com.openloom.core.controller.ai;

import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.ai.AiProxyRequestDTO;
import com.openloom.core.service.ai.IAiProxyService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;
import org.noear.solon.web.sse.SseEmitter;

/**
 * AI模型代理（开发者工具专用，OpenAI兼容流式转发）
 */
@Controller
@Mapping("/aiProxy")
@Post
public class AiProxyController {
    /**
     * 模型代理服务
     */
    @Inject
    protected IAiProxyService aiProxyService;

    /**
     * 发起流式代理请求（支持工具定义与工具角色消息）
     *
     * @param dto 代理请求
     * @return SSE事件发送器
     */
    @Mapping("/stream")
    @SuperAdmin
    public SseEmitter stream(@Validated @NotNull(message = "参数不能为null") AiProxyRequestDTO dto) {
        return aiProxyService.stream(dto);
    }
}
