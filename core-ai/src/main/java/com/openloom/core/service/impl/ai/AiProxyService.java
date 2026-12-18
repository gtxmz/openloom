package com.openloom.core.service.impl.ai;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.AiProxyRequestDTO;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.service.ai.IAiModelService;
import com.openloom.core.service.ai.IAiProxyService;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.web.sse.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI模型代理服务
 * 以OpenAI兼容协议原样转发上游流式响应（支持工具定义与工具角色消息），帧协议：meta/chunk/error/done/ping
 */
@XSlf4j
@Component
public class AiProxyService implements IAiProxyService {
    /**
     * 心跳间隔（毫秒）：无下游数据时下发ping帧，便于前端区分连接状态与事件间隔
     */
    public static final long HEARTBEAT_INTERVAL_MS = 15_000L;
    /**
     * 模型空闲超时（毫秒）的兜底默认值：实际生效值取配置 open-loom.ai.chat.idle-timeout-ms，超过该时长上游无任何事件即判定模型响应超时
     */
    public static final long IDLE_TIMEOUT_MS = 120_000L;

    /**
     * 模型配置服务
     */
    @Inject
    protected IAiModelService aiModelService;
    /**
     * 上游调用服务
     */
    @Inject
    protected AiUpstreamService aiUpstreamService;

    @Override
    public SseEmitter stream(AiProxyRequestDTO dto) {
        try {
            return doStream(dto);
        } catch (Throwable e) {
            return errorStream(e);
        }
    }

    /**
     * 校验模型能力并打开代理流
     *
     * @param dto 代理请求
     * @return SSE事件发送器
     */
    private SseEmitter doStream(AiProxyRequestDTO dto) {
        var model = aiModelService.getById(dto.getModelId());
        AssertUtils.notNull(model, "模型ID[" + dto.getModelId() + "]不存在");
        AssertUtils.isTrue(model.getType() == AiModelTypeEnum.DIALOG, "模型代理仅支持对话模型");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getEnabled()), "模型[" + model.getName() + "]已停用");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getSupportStream()),
                "模型[" + model.getName() + "]未开启流式输出能力，请在模型配置中开启后重试");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getSupportTools()),
                "模型[" + model.getName() + "]未开启工具调用能力，请在模型配置中开启后重试");
        return openStream(model, aiUpstreamService.getChatUrl(model), buildBody(model, dto));
    }

    /**
     * 构建上游请求体（消息与工具定义原样透传，未显式指定的采样参数取模型配置默认值）
     *
     * @param model 模型配置
     * @param dto   代理请求
     * @return 上游请求体
     */
    private Map<String, Object> buildBody(SysAiModelEntity model, AiProxyRequestDTO dto) {
        var body = new LinkedHashMap<String, Object>();
        body.put("model", model.getModelName());
        body.put("messages", dto.getMessages());
        body.put("stream", true);
        //要求上游在最后一个分片回传精确usage，预算只按精确值扣减
        body.put("stream_options", Map.of("include_usage", true));
        var tools = dto.getTools();
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            if (dto.getToolChoice() != null) {
                body.put("tool_choice", dto.getToolChoice());
            }
        }
        var temperature = dto.getTemperature() != null ? dto.getTemperature() : model.getTemperature();
        if (temperature != null) {
            body.put("temperature", temperature);
        }
        var maxTokens = dto.getMaxTokens() != null ? dto.getMaxTokens() : model.getMaxTokens();
        if (maxTokens != null) {
            body.put("max_tokens", maxTokens);
        }
        return body;
    }

    /**
     * 打开SSE流：首帧meta → 转发上游原始分片 → done/error帧；心跳线程负责ping与模型空闲超时判定
     *
     * @param model 模型配置
     * @param url   上游对话接口地址
     * @param body  上游请求体
     * @return SSE事件发送器
     */
    private SseEmitter openStream(SysAiModelEntity model, String url, Map<String, Object> body) {
        var state = new StreamState();
        return new SseEmitter(-1L // 超时时间-1表示不超时，但仍有闲置超时限制（server.http.idleTimeout）
        ).onError(e -> {
                    log.error("AI模型代理SSE连接异常，modelId={}", model.getId(), e);
                    stop(state);
                })
                .onCompletion(() -> stop(state))
                .onInited(s -> {
                    if (!sendFrame(s, state, metaFrame(model))) {
                        stop(state);
                        return;
                    }
                    state.heartbeat = ThreadUtils.runDelayAndRepeat(() -> heartbeat(s, state), HEARTBEAT_INTERVAL_MS);
                    var eventSource = aiUpstreamService.chatStream(model, url, body, new EventSourceListener() {
                                @Override
                                public void onEvent(EventSource eventSource, @Nullable String id, @Nullable String type, String data) {
                                    if (state.finished.get()) {
                                        return;
                                    }
                                    state.lastEventAt = System.currentTimeMillis();
                                    if (StringUtils.isEmpty(data) || "[DONE]".equals(data.strip())) {
                                        return;
                                    }
                                    if (!sendFrame(s, state, chunkFrame(data))) {
                                        stop(state);
                                    }
                                }

                                @Override
                                public void onClosed(EventSource eventSource) {
                                    if (!stop(state)) {
                                        return;
                                    }
                                    sendFrame(s, state, "{\"type\":\"done\"}");
                                    s.complete();
                                }

                                @Override
                                public void onFailure(EventSource eventSource, @Nullable Throwable t, @Nullable Response response) {
                                    if (!stop(state)) {
                                        return;
                                    }
                                    var message = buildFailureMessage(t, response);
                                    log.error("AI模型代理上游调用失败，modelId={}：{}", model.getId(), message);
                                    sendFrame(s, state, errorFrame(message));
                                    s.complete();
                                }
                            });
                    state.eventSource = eventSource;
                    if (state.finished.get()) {
                        // 收尾早于事件源建立（前端已断开或心跳已判超时）：立即取消，避免上游调用继续占用读线程
                        eventSource.cancel();
                    }
                }).onSendPost(sseEvent -> sseEvent);
    }

    /**
     * 心跳任务：刷新下游活性并按上游最后事件时间判定模型空闲超时
     *
     * @param emitter SSE事件发送器
     * @param state   流式状态
     */
    private void heartbeat(SseEmitter emitter, StreamState state) {
        if (state.finished.get()) {
            return;
        }
        var idleTimeout = aiUpstreamService.getStreamIdleTimeoutMs();
        if (System.currentTimeMillis() - state.lastEventAt > idleTimeout) {
            if (!stop(state)) {
                return;
            }
            log.warn("AI模型代理上游响应超时（{}毫秒无事件）", idleTimeout);
            sendFrame(emitter, state, errorFrame("模型响应超时，请稍后重试"));
            emitter.complete();
            return;
        }
        sendFrame(emitter, state, "{\"type\":\"ping\"}");
    }

    /**
     * 收尾（仅执行一次）：取消心跳与上游调用
     *
     * @param state 流式状态
     * @return 是否是本次调用完成收尾
     */
    private boolean stop(StreamState state) {
        if (!state.finished.compareAndSet(false, true)) {
            return false;
        }
        var heartbeat = state.heartbeat;
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
        var eventSource = state.eventSource;
        if (eventSource != null) {
            try {
                eventSource.cancel();
            } catch (Throwable ignore) {
            }
        }
        return true;
    }

    /**
     * 构建仅下发一帧错误后即关闭的SSE流
     *
     * @param e 准备阶段捕获的异常
     * @return SSE事件发送器
     */
    private SseEmitter errorStream(Throwable e) {
        String message;
        if (e instanceof BusinessException businessException) {
            message = StringUtils.isEmpty(businessException.getMsg()) ? "模型代理请求失败" : businessException.getMsg();
            log.warn("AI模型代理请求被拦截：{}", message);
        } else {
            message = "系统异常，请稍后重试";
            log.error("AI模型代理处理异常", e);
        }
        var frameJson = errorFrame(message);
        return new SseEmitter(-1L // 超时时间-1表示不超时，但仍有闲置超时限制（server.http.idleTimeout）
        ).onError(err -> log.error("AI模型代理错误流连接异常", err))
                .onInited(s -> {
                    try {
                        s.send(frameJson);
                    } catch (Throwable err) {
                        log.warn("AI模型代理错误帧发送失败（前端可能已断开）：{}", err.getMessage());
                    } finally {
                        s.complete();
                    }
                });
    }

    /**
     * 发送SSE帧（同一连接的心跳与上游分片可能来自不同线程，加锁保证帧完整）
     *
     * @param emitter SSE事件发送器
     * @param state   流式状态
     * @param frame   帧文本
     * @return 是否发送成功（前端断开时返回false）
     */
    private boolean sendFrame(SseEmitter emitter, StreamState state, String frame) {
        synchronized (state) {
            try {
                emitter.send(frame);
                return true;
            } catch (Throwable e) {
                log.warn("AI模型代理SSE发送失败（前端可能已断开）：{}", e.getMessage());
                return false;
            }
        }
    }

    /**
     * 构建meta帧（模型标识与能力，供前端计算上下文水位与能力开关；Long按字符串下发避免精度丢失）
     *
     * @param model 模型配置
     * @return 帧文本
     */
    private String metaFrame(SysAiModelEntity model) {
        var meta = new LinkedHashMap<String, Object>();
        meta.put("type", "meta");
        meta.put("modelId", String.valueOf(model.getId()));
        meta.put("modelName", model.getModelName());
        meta.put("contextWindow", model.getContextWindow());
        meta.put("supportTools", model.getSupportTools());
        meta.put("supportStream", model.getSupportStream());
        return JsonUtils.serialize(meta);
    }

    /**
     * 构建分片帧（上游JSON原样内联，避免反序列化再序列化带来的字段改写与体积膨胀）
     *
     * @param data 上游分片JSON
     * @return 帧文本
     */
    private String chunkFrame(String data) {
        if (data.indexOf('\n') >= 0) {
            //多行数据无法直接内联，按字符串承载交由前端二次解析
            return JsonUtils.serialize(Map.of("type", "chunk", "data", data));
        }
        return "{\"type\":\"chunk\",\"data\":" + data + "}";
    }

    /**
     * 构建错误帧
     *
     * @param message 提示信息
     * @return 帧文本
     */
    private String errorFrame(String message) {
        return JsonUtils.serialize(Map.of("type", "error", "message", message));
    }

    /**
     * 组装上游失败的提示信息（优先HTTP状态码，其次异常信息）
     *
     * @param t        上游异常
     * @param response 上游响应
     * @return 提示信息
     */
    private String buildFailureMessage(@Nullable Throwable t, @Nullable Response response) {
        if (response != null) {
            return "模型调用失败：HTTP " + response.code();
        }
        var message = t == null ? null : t.getMessage();
        return StringUtils.isEmpty(message) ? "模型调用失败，请稍后重试" : message;
    }

    /**
     * 流式状态
     */
    private static final class StreamState {
        /**
         * 是否已收尾
         */
        private final AtomicBoolean finished = new AtomicBoolean(false);
        /**
         * 上游事件流（用于取消）
         */
        private volatile EventSource eventSource;
        /**
         * 心跳任务（用于取消）
         */
        private volatile ScheduledFuture<?> heartbeat;
        /**
         * 上游最后事件时间（用于空闲超时判定）
         */
        private volatile long lastEventAt = System.currentTimeMillis();
    }
}
