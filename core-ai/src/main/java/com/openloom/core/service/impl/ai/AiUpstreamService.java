package com.openloom.core.service.impl.ai;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.domain.ai.EmbeddingRequest;
import com.openloom.common.domain.ai.EmbeddingResponse;
import com.openloom.common.domain.ai.ModelRequest;
import com.openloom.common.domain.ai.ModelResponse;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.HttpRequestException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.core.service.api.IApiClientService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.impl.http.HttpSupport;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.HttpUrl;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.util.concurrent.TimeUnit;

/**
 * AI模型上游调用服务
 * 采用HttpUtils直连上游（OpenAI兼容协议），不经系统接口配置与请求日志链路，供模型测试、文档编码、聊天对话等场景使用
 */
@XSlf4j
@Component
public class AiUpstreamService {
    /**
     * 默认的对话接口路径
     */
    public static final String DEFAULT_CHAT_PATH = "/chat/completions";
    /**
     * 默认的向量化接口路径
     */
    public static final String DEFAULT_EMBEDDING_PATH = "/embeddings";
    /**
     * 默认连接超时（毫秒）
     */
    private static final long DEFAULT_CONNECT_TIMEOUT_MS = 10_000L;
    /**
     * 默认读超时（毫秒）：上游长时间无字节返回即中断，避免挂起长期占用线程
     */
    private static final long DEFAULT_READ_TIMEOUT_MS = 180_000L;
    /**
     * 默认整体调用超时（毫秒）
     */
    private static final long DEFAULT_CALL_TIMEOUT_MS = 600_000L;
    /**
     * 默认流式对话空闲超时（毫秒）：超过该时长无上游事件即判定模型无响应
     */
    private static final long DEFAULT_IDLE_TIMEOUT_MS = 120_000L;

    @Inject
    protected IApiClientService apiClientService;
    @Inject
    protected IConfigService configService;

    /**
     * 连接超时（毫秒）
     */
    private volatile long connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
    /**
     * 读超时（毫秒）
     */
    private volatile long readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
    /**
     * 整体调用超时（毫秒）
     */
    private volatile long callTimeoutMs = DEFAULT_CALL_TIMEOUT_MS;
    /**
     * 流式对话空闲超时（毫秒）
     */
    private volatile long streamIdleTimeoutMs = DEFAULT_IDLE_TIMEOUT_MS;

    /**
     * 启动时装载超时配置（缺失或非正数取兜底值：0 不表示无限；读取失败保留默认值不影响启动）
     */
    @Init
    public void init() {
        try {
            connectTimeoutMs = positive(configService.getLong(ConfigKey.AI_UPSTREAM_CONNECT_TIMEOUT_MS), DEFAULT_CONNECT_TIMEOUT_MS);
            readTimeoutMs = positive(configService.getLong(ConfigKey.AI_UPSTREAM_READ_TIMEOUT_MS), DEFAULT_READ_TIMEOUT_MS);
            callTimeoutMs = positive(configService.getLong(ConfigKey.AI_UPSTREAM_CALL_TIMEOUT_MS), DEFAULT_CALL_TIMEOUT_MS);
            streamIdleTimeoutMs = positive(configService.getLong(ConfigKey.AI_CHAT_IDLE_TIMEOUT_MS), DEFAULT_IDLE_TIMEOUT_MS);
        } catch (Throwable e) {
            log.warn("AI上游超时配置读取失败，使用默认值：{}", e.getMessage());
        }
    }

    /**
     * 取正数配置值（缺失或非正数返回兜底值）
     *
     * @param value        配置值
     * @param defaultValue 兜底值
     * @return 生效值
     */
    private static long positive(@Nullable Long value, long defaultValue) {
        return value == null || value <= 0 ? defaultValue : value;
    }

    /**
     * 获取流式对话空闲超时（毫秒），供对话与模型代理链路共用同一判定口径
     *
     * @return 空闲超时毫秒数
     */
    public long getStreamIdleTimeoutMs() {
        return streamIdleTimeoutMs;
    }

    /**
     * 创建指向模型上游的POST请求
     * 配置了接口客户端时复用其代理与SSL设置，但读超时/整体超时配成0（OkHttp语义为不限制）时按兜底值收敛；
     * 未配置客户端时直接使用兜底超时，保证上游挂起不会无限占用线程
     *
     * @param model 模型配置
     * @param url   请求地址
     * @param body  请求体对象（字符串则直接作为内容）
     * @return HttpSupport
     */
    private HttpSupport createRequest(SysAiModelEntity model, String url, Object body) {
        HttpSupport http;
        if (model.getClientId() != null) {
            var client = apiClientService.getHttpClientById(model.getClientId());
            AssertUtils.notNull(client, "接口客户端ID[" + model.getClientId() + "]不存在");
            var builder = client.newBuilder();
            var bounded = false;
            if (client.readTimeoutMillis() <= 0) {
                builder.readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS);
                bounded = true;
            }
            if (client.callTimeoutMillis() <= 0) {
                builder.callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS);
                bounded = true;
            }
            http = HttpSupport.post(url).client(bounded ? builder.build() : client);
        } else {
            http = HttpSupport.post(url).client(b -> b.connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                    .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS));
        }
        if (StringUtils.isNotEmpty(model.getApiKey())) {
            http.header("Authorization", "Bearer " + model.getApiKey());
        }
        return http.jsonBody(body);
    }

    /**
     * 非流式执行请求并返回响应体文本
     *
     * @param model 模型配置
     * @param url   请求地址
     * @param body  请求体对象
     * @return 响应体文本
     * @throws ArgumentException 请求失败或上游返回非成功状态码时抛出
     */
    @Nullable
    public String execute(SysAiModelEntity model, String url, Object body) {
        HttpResult result;
        try {
            result = createRequest(model, url, body).executeResult();
        } catch (HttpRequestException e) {
            log.error("模型调用异常，url：{}", url, e);
            throw new ArgumentException("模型调用失败：" + e.getMessage());
        }
        if (!result.successful()) {
            var respBody = result.bodyText();
            log.error("模型调用失败，url：{}，状态码：{}，响应：{}", url, result.statusCode(), respBody);
            throw new ArgumentException("模型调用失败：HTTP " + result.statusCode()
                    + (StringUtils.isEmpty(respBody) ? "" : "，" + abbreviate(respBody)));
        }
        return result.bodyText();
    }

    /**
     * 发起非流式对话请求
     *
     * @param model   模型配置
     * @param request 对话请求体
     * @return 模型响应，响应体为空时返回null
     */
    @Nullable
    public ModelResponse chat(SysAiModelEntity model, ModelRequest request) {
        var body = execute(model, getChatUrl(model), request);
        return StringUtils.isEmpty(body) ? null : JsonUtils.deserialize(body, ModelResponse.class);
    }

    /**
     * 发起流式对话请求
     *
     * @param model    模型配置
     * @param request  对话请求体（stream须为true）
     * @param listener SSE事件监听器
     * @return EventSource对象，可用于取消请求
     */
    public EventSource chatStream(SysAiModelEntity model, ModelRequest request, EventSourceListener listener) {
        return chatStream(model, getChatUrl(model), request, listener);
    }

    /**
     * 发起流式对话请求（指定上游地址与请求体）
     *
     * @param model    模型配置
     * @param url      上游对话接口地址
     * @param body     对话请求体（stream须为true）
     * @param listener SSE事件监听器
     * @return EventSource对象，可用于取消请求
     */
    public EventSource chatStream(SysAiModelEntity model, String url, Object body, EventSourceListener listener) {
        AssertUtils.notNull(listener, "EventSourceListener不能为空");
        return createRequest(model, url, body).executeSse(listener);
    }

    /**
     * 发起非流式向量化请求
     *
     * @param model   模型配置
     * @param request 向量化请求体
     * @return 向量化响应，响应体为空时返回null
     */
    @Nullable
    public EmbeddingResponse embedding(SysAiModelEntity model, EmbeddingRequest request) {
        var body = execute(model, getEmbeddingUrl(model), request);
        return StringUtils.isEmpty(body) ? null : JsonUtils.deserialize(body, EmbeddingResponse.class);
    }

    /**
     * 获取模型的对话接口地址
     *
     * @param model 模型配置
     * @return 对话接口地址
     */
    public String getChatUrl(SysAiModelEntity model) {
        var path = StringUtils.isEmpty(model.getChatPath()) ? DEFAULT_CHAT_PATH : model.getChatPath();
        return buildUrl(model.getBaseUrl(), path);
    }

    /**
     * 获取模型的向量化接口地址
     *
     * @param model 模型配置
     * @return 向量化接口地址
     */
    public String getEmbeddingUrl(SysAiModelEntity model) {
        var path = StringUtils.isEmpty(model.getEmbeddingPath()) ? DEFAULT_EMBEDDING_PATH : model.getEmbeddingPath();
        return buildUrl(model.getBaseUrl(), path);
    }

    /**
     * 拼接基础地址与接口路径
     *
     * @param baseUrl 接口基础地址（如 https://api.openai.com/v1）
     * @param path    接口路径（如 /chat/completions）
     * @return 完整请求地址
     */
    private String buildUrl(String baseUrl, String path) {
        AssertUtils.notEmpty(baseUrl, "接口基础地址不能为空");
        var url = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        url += path.startsWith("/") ? path : "/" + path;
        var httpUrl = HttpUrl.parse(url);
        AssertUtils.notNull(httpUrl, "接口地址[" + url + "]格式错误");
        return httpUrl.toString();
    }

    /**
     * 截断过长的文本（用于错误信息展示）
     *
     * @param str 原文本
     * @return 截断后的文本
     */
    private String abbreviate(String str) {
        if (str == null) {
            return null;
        }
        return str.length() > 500 ? str.substring(0, 500) + "..." : str;
    }
}