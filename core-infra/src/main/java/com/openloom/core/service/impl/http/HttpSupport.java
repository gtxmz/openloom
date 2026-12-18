package com.openloom.core.service.impl.http;

import com.openloom.core.utils.FormDataPart;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.auth.AuthSupport;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.date.TimeInterval;
import cn.hutool.core.util.StrUtil;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BeanException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.HttpRequestException;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.*;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.constant.HttpUtilsBodyTypeEnum;
import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.SysApiConfigDTO;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.log.SysReqLogEntity;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.dataflow.spi.DataflowHttpRequest;
import com.openloom.core.listener.HttpResultAnalyzer;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.api.IApiClientService;
import com.openloom.core.service.api.IApiConfigService;
import com.openloom.core.service.impl.log.PayloadStore;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.*;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;
import okio.Buffer;
import okio.ByteString;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;
import org.noear.solon.core.util.MimeType;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * http请求类，使用的是okhttp框架，增加了自动存储外发日志的功能。同时支持失败后的自动重推
 * 只封装了常用的get、post、put、delete请求
 * <p>
 * 两套入口：
 * <ul>
 *     <li>按接口配置调用：of(code) / of(id)，需先配置好ApiConfig（code,name,请求方法,请求头,jsonpath,重试间隔,最大重试次数）
 *     以及ApiClient（网络方面的配置，如代理服务器,端口,账号密码,忽略证书错误,各种超时时间，可以多个ApiConfig共用一个ApiClient），
 *     会记录外发日志并支持失败后的自动重推</li>
 *     <li>直连调用：get(url) / post(url) / put(url) / delete(url) / request(url, method)，
 *     不需要预先定义接口配置，不记录外发日志、不自动重推，默认按HTTP状态码2xx判定成功；
 *     可通过client(...) / apiClient(...)指定网络配置，client(Consumer)可在默认客户端克隆上定制超时、重定向等；
 *     需要在调用方判定状态码、读取响应头或原始字节时用executeResult()返回HttpResult，
 *     发送预编码字节体用rawBody(byte[], MediaType)，SSE流式用executeSse(listener)</li>
 * </ul>
 * <p>
 * 直连调用统一做只读登录校验：模拟登录（SIMULATE）状态下拒绝外发，无登录态（定时任务等）放行。
 * 业务代码不得绕过本类自建OkHttpClient或直接使用hutool HttpRequest发请求。</p>
 */
@XSlf4j
public class HttpSupport implements DataflowHttpRequest {
    public static class Body {
        public Object value;
        public HttpUtilsBodyTypeEnum type;
        /**
         * 原始字节请求体的Content-Type，仅RAW类型使用，可为null
         */
        public MediaType contentType;
    }

    private OkHttpClient client;
    private Request request;
    private HttpUrl.Builder urlBuilder;
    private final Request.Builder requestBuilder;
    private final Body body = new Body();
    private final SysApiConfigDTO apiConfig;
    private boolean hasFile = false;
    private boolean resultOk = false;
    private boolean needLog = true;
    private static IApiConfigService apiConfigService = null;
    private static IApiClientService apiClientService = null;
    private static PayloadStore payloadStore = null;
    /**
     * 默认的普通请求客户端，直连请求未指定客户端时使用
     */
    private static volatile OkHttpClient defaultClient = null;
    /**
     * 默认的SSE客户端，读超时与整体超时关闭，避免空闲流被掐断
     */
    private static volatile OkHttpClient defaultSseClient = null;
    /**
     * 默认客户端的总并发请求上限
     */
    private static final int DEFAULT_MAX_REQUESTS = 64;
    /**
     * 默认客户端的单主机并发请求上限：避免单个慢速外部服务占满全部连接
     */
    private static final int DEFAULT_MAX_REQUESTS_PER_HOST = 8;
    /**
     * 默认客户端的空闲连接池上限
     */
    private static final int DEFAULT_MAX_IDLE_CONNECTIONS = 32;
    /**
     * 默认客户端空闲连接的保活时长（分钟）
     */
    private static final long DEFAULT_KEEP_ALIVE_MINUTES = 5L;
    /**
     * 默认客户端整体超时（秒）
     */
    private static final int DEFAULT_CALL_TIMEOUT_SECONDS = 30;
    /**
     * 响应体读取的默认大小上限（字节）：10MB
     */
    private static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024;
    /**
     * SSE 日志保留的最近事件条数上限：长连接高频事件下只保留最近 N 条，避免内存无界增长
     */
    private static final int SSE_LOG_MAX_EVENTS = 200;
    /**
     * 本实例是否直连请求（不走接口配置、不记录外发日志）
     */
    private final boolean direct;
    /**
     * 是否由调用方指定了客户端（client/apiClient）
     */
    private boolean customClient = false;
    /**
     * 请求日志ID，仅在需要记录日志时生成
     */
    private Long id;
    private SysReqLogEntity reqLog;
    private String scriptResult;
    private List<Object> sseResult;
    // 是否可重推（如带文件的多媒体表单类的请求不支持重推）
    private boolean retryable = true;
    // 重试间隔，默认120秒
    private int interval = 120;
    // 最大重试次数，默认不重试
    private int maxRetry = 0;
    // 已重试次数
    private int retryCount = 0;

    private static void checkBean() {
        if (apiConfigService == null) {
            apiConfigService = BeanUtils.getBean(IApiConfigService.class);
            if (apiConfigService == null) {
                throw new BeanException("获取Bean[IApiConfigService]失败");
            }
        }
        if (apiClientService == null) {
            apiClientService = BeanUtils.getBean(IApiClientService.class);
            if (apiClientService == null) {
                throw new BeanException("获取Bean[IApiClientService]失败");
            }
        }
        if (payloadStore == null) {
            payloadStore = BeanUtils.getBean(PayloadStore.class);
            if (payloadStore == null) {
                throw new BeanException("获取Bean[PayloadStore]失败");
            }
        }
    }

    /**
     * 私有化，不允许外部调用
     */
    private HttpSupport(HttpUrl.Builder urlBuilder, Request.Builder builder,
                      SysApiConfigDTO apiConfig) {
        this.urlBuilder = urlBuilder;
        this.requestBuilder = builder;
        this.apiConfig = apiConfig;
        this.direct = false;
        var apiClientEntity = apiClientService.getById(apiConfig.getClientId());
        client = apiClientService.getHttpClientById(apiConfig.getClientId());
        if (client == null) {
            throw new ArgumentException("apiClientId:" + apiConfig.getClientId() + "不存在");
        }
        if (apiConfig.getInterval() != null) {
            interval = apiConfig.getInterval();
        }
        if (apiConfig.getMaxRetry() != null) {
            maxRetry = apiConfig.getMaxRetry();
        }
        applyHeaderMap(builder, apiClientEntity.getHeaderMap());
    }

    /**
     * 直连请求的构造器：不查接口配置与客户端配置，默认不记录外发日志
     *
     * @param urlBuilder 请求地址构造器
     * @param builder    请求构造器
     * @param apiConfig  内存态的接口配置，仅承载url、请求方法与展示用标识
     * @param client     请求客户端
     * @param direct     是否直连请求
     */
    private HttpSupport(HttpUrl.Builder urlBuilder, Request.Builder builder,
                      SysApiConfigDTO apiConfig, OkHttpClient client, boolean direct) {
        this.urlBuilder = urlBuilder;
        this.requestBuilder = builder;
        this.apiConfig = apiConfig;
        this.client = client;
        this.direct = direct;
        this.needLog = !direct;
    }

    /**
     * 根据接口编码创建一个请求，必须是在已登录的上下文环境下调用
     * 若在定时任务等无登录信息的情况下需要手动设置compId（AuthSupport.setCompId(xxx)），否则会抛NotLoginException
     *
     * @param code 接口编码
     * @return this
     */
    public static HttpSupport of(String code) {
        AssertUtils.notEmpty(code, "接口编码不能为空");
        checkBean();
        var apiConfig = apiConfigService.getByCode(code);
        AssertUtils.notNull(apiConfig, "接口编码[" + code + "]不存在");
        return of(apiConfig);
    }

    /**
     * 根据接口配置ID创建一个请求，必须是在已登录的上下文环境下调用
     * 若在定时任务等无登录信息的情况下需要手动设置compId（AuthSupport.setCompId(xxx)），否则会抛NotLoginException
     *
     * @param apiConfigId 接口配置ID
     * @return this
     */
    public static HttpSupport of(Long apiConfigId) {
        AssertUtils.notNull(apiConfigId, "接口配置ID不能为空");
        checkBean();
        var apiConfig = apiConfigService.getById(apiConfigId);
        AssertUtils.notNull(apiConfig, "接口配置ID[" + apiConfigId + "]不存在");
        return of(apiConfig);
    }

    private static HttpSupport of(SysApiConfigEntity apiConfig) {
        AssertUtils.notNull(apiConfig, "接口配置不能为空");
        AssertUtils.notEmpty(apiConfig.getUrl(), "接口url不能为空");
        checkBean();
        var httpUrl = HttpUrl.parse(apiConfig.getUrl());
        AssertUtils.notNull(httpUrl, "接口url[" + apiConfig.getUrl() + "]格式错误");
        var urlBuilder = httpUrl.newBuilder();
        var requestBuilder = new Request.Builder();
        var headersBuilder = new Headers.Builder();
        if (apiConfig.getHeaderMap() != null) {
            apiConfig.getHeaderMap().forEach((key, value) -> {
                if (ListUtils.isNotEmpty(value)) {
                    value.forEach(v -> headersBuilder.add(key, v));
                }
            });
        }
        requestBuilder.headers(headersBuilder.build());
        return new HttpSupport(urlBuilder, requestBuilder, apiConfig.toDTO());
    }

    /**
     * 创建一个GET直连请求，不需要预先定义接口配置，也不记录外发日志、不自动重推
     * 默认按HTTP状态码2xx判定成功，也可在execute时传入结果分析器
     *
     * @param url 请求地址
     * @return this
     */
    public static HttpSupport get(String url) {
        return request(url, HttpMethodEnum.GET);
    }

    /**
     * 创建一个POST直连请求，不需要预先定义接口配置，也不记录外发日志、不自动重推
     *
     * @param url 请求地址
     * @return this
     */
    public static HttpSupport post(String url) {
        return request(url, HttpMethodEnum.POST);
    }

    /**
     * 创建一个PUT直连请求，不需要预先定义接口配置，也不记录外发日志、不自动重推
     *
     * @param url 请求地址
     * @return this
     */
    public static HttpSupport put(String url) {
        return request(url, HttpMethodEnum.PUT);
    }

    /**
     * 创建一个DELETE直连请求，不需要预先定义接口配置，也不记录外发日志、不自动重推
     *
     * @param url 请求地址
     * @return this
     */
    public static HttpSupport delete(String url) {
        return request(url, HttpMethodEnum.DELETE);
    }

    /**
     * 创建一个直连请求，不需要预先定义接口配置，也不记录外发日志、不自动重推
     * 默认按HTTP状态码2xx判定成功，也可在execute时传入结果分析器
     *
     * @param url    请求地址
     * @param method 请求方法
     * @return this
     */
    public static HttpSupport request(String url, HttpMethodEnum method) {
        AssertUtils.notEmpty(url, "接口url不能为空");
        AssertUtils.notNull(method, "请求方法不能为空");
        var httpUrl = HttpUrl.parse(url);
        AssertUtils.notNull(httpUrl, "接口url[" + url + "]格式错误");
        var apiConfig = new SysApiConfigDTO();
        apiConfig.setCode("DIRECT");
        apiConfig.setName("直连请求");
        apiConfig.setUrl(url);
        apiConfig.setMethod(method);
        return new HttpSupport(httpUrl.newBuilder(), new Request.Builder(), apiConfig, defaultClient(), true);
    }

    /**
     * 指定直连请求使用的客户端，仅直连请求可用
     *
     * @param client OkHttpClient
     * @return this
     */
    public HttpSupport client(OkHttpClient client) {
        assertDirect("client");
        AssertUtils.notNull(client, "OkHttpClient不能为空");
        this.client = client;
        this.customClient = true;
        return this;
    }

    /**
     * 在当前客户端基础上定制网络配置（超时、重定向跟随等），仅直连请求可用
     * 基于当前客户端克隆构建，共享其连接池与调度器，不会产生额外的连接池开销
     *
     * @param customizer 客户端构造器定制器
     * @return this
     */
    public HttpSupport client(Consumer<OkHttpClient.Builder> customizer) {
        assertDirect("client");
        AssertUtils.notNull(customizer, "客户端定制器不能为空");
        var builder = client.newBuilder();
        customizer.accept(builder);
        this.client = builder.build();
        this.customClient = true;
        return this;
    }

    /**
     * 复用已保存的接口客户端配置（代理、忽略证书、超时、额外请求头），仅直连请求可用
     *
     * @param apiClientId 接口客户端ID
     * @return this
     */
    public HttpSupport apiClient(Long apiClientId) {
        assertDirect("apiClient");
        AssertUtils.notNull(apiClientId, "接口客户端ID不能为空");
        checkApiClientBean();
        var entity = apiClientService.getById(apiClientId);
        client = apiClientService.getHttpClientById(apiClientId);
        AssertUtils.notNull(client, "接口客户端ID[" + apiClientId + "]未构建出OkHttpClient");
        customClient = true;
        applyHeaderMap(requestBuilder, entity.getHeaderMap());
        return this;
    }

    /**
     * 直接使用传入的接口客户端配置（代理、忽略证书、超时、额外请求头），不查库、不落库，仅直连请求可用
     * 每次调用都会新建客户端（连接池不复用），适合低频调用；高频场景请使用已保存的客户端或直接传入OkHttpClient
     *
     * @param entity 接口客户端配置
     * @return this
     */
    public HttpSupport apiClient(SysApiClientEntity entity) {
        assertDirect("apiClient");
        AssertUtils.notNull(entity, "接口客户端配置不能为空");
        checkApiClientBean();
        client = apiClientService.buildHttpClient(entity);
        customClient = true;
        applyHeaderMap(requestBuilder, entity.getHeaderMap());
        return this;
    }

    /**
     * 校验当前请求为直连请求
     *
     * @param action 操作名
     */
    private void assertDirect(String action) {
        if (!direct) {
            throw new ArgumentException(action + "()仅直连请求可用，按接口配置发起的请求请使用接口配置中的客户端");
        }
    }

    /**
     * 校验并获取接口客户端服务
     */
    private static void checkApiClientBean() {
        if (apiClientService == null) {
            apiClientService = BeanUtils.getBean(IApiClientService.class);
            if (apiClientService == null) {
                throw new BeanException("获取Bean[IApiClientService]失败");
            }
        }
    }

    /**
     * 把接口客户端配置中的额外请求头合并到请求上
     *
     * @param builder   请求构造器
     * @param headerMap 请求头
     */
    private static void applyHeaderMap(Request.Builder builder, Map<String, List<String>> headerMap) {
        if (headerMap != null) {
            headerMap.forEach((key, value) -> {
                if (StringUtils.isNotEmpty(key)) {
                    builder.header(key, String.join(";", value));
                }
            });
        }
    }

    /**
     * 获取默认的普通请求客户端
     *
     * @return OkHttpClient
     */
    private static OkHttpClient defaultClient() {
        var result = defaultClient;
        if (result == null) {
            synchronized (HttpSupport.class) {
                result = defaultClient;
                if (result == null) {
                    var dispatcher = new Dispatcher();
                    //限制总并发与单主机并发：一个慢速外部服务不能占满线程与连接
                    dispatcher.setMaxRequests(DEFAULT_MAX_REQUESTS);
                    dispatcher.setMaxRequestsPerHost(DEFAULT_MAX_REQUESTS_PER_HOST);
                    result = new OkHttpClient.Builder()
                            .dispatcher(dispatcher)
                            .connectionPool(new ConnectionPool(DEFAULT_MAX_IDLE_CONNECTIONS,
                                    DEFAULT_KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
                            //整体超时兜底：被调方持续返回数据或分段慢写时，按分片计时的读超时无法让调用结束
                            .callTimeout(cfgCallTimeoutSeconds(), TimeUnit.SECONDS)
                            //默认不跟随重定向：被调方的3xx可把请求导向任意地址（含内网），需要时由调用方显式开启
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .build();
                    defaultClient = result;
                }
            }
        }
        return result;
    }

    /**
     * 获取默认的SSE客户端，读超时与整体超时关闭，避免空闲流被掐断
     *
     * @return OkHttpClient
     */
    private static OkHttpClient defaultSseClient() {
        var result = defaultSseClient;
        if (result == null) {
            synchronized (HttpSupport.class) {
                result = defaultSseClient;
                if (result == null) {
                    result = new OkHttpClient.Builder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(0, TimeUnit.MILLISECONDS)
                            .callTimeout(0, TimeUnit.MILLISECONDS)
                            .build();
                    defaultSseClient = result;
                }
            }
        }
        return result;
    }

    /**
     * 获取本次请求的日志ID，仅在需要记录日志时生成，直连请求不生成
     *
     * @return 日志ID，直连请求返回null
     */
    private Long logId() {
        if (direct) {
            return null;
        }
        if (id == null) {
            synchronized (this) {
                if (id == null) {
                    id = IdUtils.getId();
                }
            }
        }
        return id;
    }

    /**
     * 设置接口url地址，一般不需要用到，调用of时会自动读取配置并设置请求的url，重推时需要调用这个，因为有些参数加到url上了
     *
     * @param url url
     * @return this
     */
    public HttpSupport url(String url) {
        AssertUtils.notEmpty(url, "接口url不能为空");
        var httpUrl = HttpUrl.parse(url);
        AssertUtils.notNull(httpUrl, "接口url[" + url + "]格式错误");
        urlBuilder = httpUrl.newBuilder();
        return this;
    }

    /**
     * 设置一个header，覆盖模式，重复则替换之前的值
     *
     * @param key   Header名
     * @param value Header值
     * @return this
     */
    public HttpSupport header(String key, String value) {
        requestBuilder.header(key, value);
        return this;
    }

    /**
     * 添加一个header
     *
     * @param key   Header名
     * @param value Header值
     * @return this
     */
    public HttpSupport addHead(String key, String value) {
        requestBuilder.addHeader(key, value);
        return this;
    }

    /**
     * 增加url参数
     *
     * @param key   参数名
     * @param value 参数值
     * @return this
     */
    public HttpSupport addQueryParam(String key, String value) {
        urlBuilder.addQueryParameter(key, value);
        return this;
    }

    /**
     * 设置表单数据（application/x-www-form-urlencoded）
     * Get请求下会加到url上，非Get请求会放到body里
     *
     * @param form 表单
     * @return this
     */
    public HttpSupport formBody(Map<String, String> form) {
        body.type = HttpUtilsBodyTypeEnum.FORM;
        body.value = form;
        return this;
    }

    /**
     * 设置多媒体表单数据（multipart/form-data）
     *
     * @param data 表单数据列表，每项的内容可以是文件，也可以是字符串
     * @return this
     */
    public HttpSupport multipartFormBody(List<FormDataPart> data) {
        body.type = HttpUtilsBodyTypeEnum.MULTIPART_FORM;
        body.value = data;
        return this;
    }

    /**
     * 设置json请求体，如果是字符串则直接放入body中，如果不是则会序列化为JSON字符串再放入
     * content-type: application/json
     *
     * @param data json请求体
     * @return this
     */
    public HttpSupport jsonBody(Object data) {
        body.type = HttpUtilsBodyTypeEnum.JSON;
        body.value = data;
        return this;
    }

    /**
     * 设置xml请求体
     * content-type: application/xml
     *
     * @param data xml请求体
     * @return this
     */
    public HttpSupport xmlBody(String data) {
        body.type = HttpUtilsBodyTypeEnum.XML;
        body.value = data;
        return this;
    }

    /**
     * 设置原始字节请求体，仅直连请求可用
     * 适用于已自行编码的请求体（如gzip压缩后的数据），Content-Type由contentType决定
     *
     * @param data        原始字节请求体
     * @param contentType 请求体的Content-Type，可为null
     * @return this
     */
    public HttpSupport rawBody(byte[] data, MediaType contentType) {
        assertDirect("rawBody");
        body.type = HttpUtilsBodyTypeEnum.RAW;
        body.value = data;
        body.contentType = contentType;
        return this;
    }

    /**
     * 设置是否记录日志
     *
     * @param recordLogs 是否记录日志
     * @return this
     */
    public HttpSupport recordLogs(boolean recordLogs) {
        if (direct && recordLogs) {
            throw new ArgumentException("直连请求不支持记录外发日志");
        }
        this.needLog = recordLogs;
        return this;
    }

    /**
     * 设置日志，主要用于重推时，不会再创建新的reqLog，而是使用传入的logEntity
     *
     * @param logEntity 日志实体类
     * @return this
     */
    public HttpSupport setLog(SysReqLogEntity logEntity) {
        if (direct) {
            throw new ArgumentException("直连请求不支持设置请求日志");
        }
        reqLog = logEntity;
        id = logEntity.getId();
        return this;
    }

    @NonNull
    public EventSource executeSse(EventSourceListener listener) {
        AssertUtils.notNull(listener, "EventSourceListener不能为空");
        // 直连请求未指定客户端时使用专用的SSE客户端，避免默认读超时掐断空闲流
        var factory = EventSources.createFactory(customClient ? client : (direct ? defaultSseClient() : client));
        final Response[] rsp = {null};
        Long userId = needLog ? AuthSupport.getLoginId() : null;
        var time = LocalDateTime.now();
        var timer = DateUtil.timer();
        var compId = needLog ? AuthSupport.getCompIdNotNull() : null;
        EventSourceListener eventSourceListener = new EventSourceListener() {
            @Override
            public void onOpen(@NonNull EventSource eventSource, @NonNull Response response) {
                resultOk = true;
                rsp[0] = response;
                super.onOpen(eventSource, response);
                listener.onOpen(eventSource, response);
            }

            @Override
            public void onEvent(@NonNull EventSource eventSource, @Nullable String id, @Nullable String type, @NonNull String data) {
                // 直连请求不记录日志，无需累积事件结果，避免长连接内存无界增长
                if (needLog) {
                    if (sseResult == null) {
                        sseResult = new ArrayList<>();
                    }
                    Object obj;
                    try {
                        obj = JsonUtils.deserialize(data);
                    } catch (Exception ignore) {
                        obj = data;
                    }
                    //只保留最近 SSE_LOG_MAX_EVENTS 条：长连接+高频事件下无限累积会让内存持续增长
                    if (sseResult.size() >= SSE_LOG_MAX_EVENTS) {
                        sseResult.remove(0);
                    }
                    sseResult.add(obj);
                }
                //   接受消息 data
                super.onEvent(eventSource, id, type, data);
                listener.onEvent(eventSource, id, type, data);
            }

            @Override
            public void onClosed(@NonNull EventSource eventSource) {
                if (needLog) {
                    ThreadUtils.run(() -> {
                        try {
                            AuthSupport.setCompId(compId);
                            sseLog2db(time, JsonUtils.serialize(sseResult), timer.interval(), rsp[0], userId);
                        } catch (Exception e) {
                            log.error("sse日志记录失败", e);
                        }
                        AuthSupport.clear();
                    });
                }
                super.onClosed(eventSource);
                listener.onClosed(eventSource);
            }

            @Override
            public void onFailure(@NonNull EventSource eventSource, @Nullable Throwable t, @Nullable Response response) {
                resultOk = false;
                if (needLog) {
                    ThreadUtils.run(() -> {
                        try {
                            AuthSupport.setCompId(compId);
                            var errorMsg = t == null ? null : t.getMessage();
                            String respMsg = null;
                            try {
                                respMsg = response == null ? null
                                        : new String(readBodyLimited(response.body()), StandardCharsets.UTF_8);
                            } catch (IOException e) {
                                log.error("获取Response的Body失败");
                            }
                            sseLog2db(time, ListUtils.isEmpty(sseResult) ? (errorMsg == null ? respMsg : errorMsg) : JsonUtils.serialize(sseResult), timer.interval(), rsp[0], userId);
                        } catch (Exception e) {
                            log.error("sse日志记录失败", e);
                        }
                        AuthSupport.clear();
                    });
                }
                super.onFailure(eventSource, t, response);
                listener.onFailure(eventSource, t, response);
            }
        };
        return factory.newEventSource(getRequest(), eventSourceListener);
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private Request getRequest() {
        scriptResult = "未配置脚本";
        if (StringUtils.isNotEmpty(apiConfig.getScript())) {
            try {
                var context = new HashMap<String, Object>();
                context.put("requestBuilder", requestBuilder);
                context.put("urlBuilder", urlBuilder);
                context.put("apiConfig", apiConfig);
                context.put("body", body);
                var codeSpec = apiConfigService.getRequestScriptCodeSpec(apiConfig.getCode());
                Object result = codeSpec == null ? null : OpenloomScripts.eval(ScriptScene.API_CONNECTOR, codeSpec, context, apiConfig.getTimeout(),
                        ScriptIdentity.of("sys_api_config", apiConfig.getId() != null ? apiConfig.getId() : apiConfig.getCode(), "script"));
                scriptResult = "执行成功";
                if (result != null) {
                    scriptResult += "，脚本返回结果：" + JsonUtils.serialize(result);
                }
            } catch (Throwable e) {
                log.error("执行接口处理脚本失败，接口编码:{},日志ID:{}", apiConfig.getCode(), logId(), e);
                scriptResult = "脚本执行失败：" + e.getMessage();
            }
        }

        RequestBody requestBody = null;
        if (body.value != null) {
            switch (body.type) {
                case FORM:
                    var form = (Map<String, String>) body.value;
                    if (!apiConfig.getMethod().equals(HttpMethodEnum.GET)) {
                        var formBodyBuilder = new FormBody.Builder();
                        form.forEach(formBodyBuilder::add);
                        requestBody = formBodyBuilder.build();
                    } else {
                        form.forEach(urlBuilder::addQueryParameter);
                    }
                    break;
                case MULTIPART_FORM:
                    var builder = new MultipartBody.Builder().setType(MultipartBody.FORM);
                    var data = (List<FormDataPart>) body.value;
                    data.forEach(part -> {
                        if (part != null) {
                            AssertUtils.notEmpty(part.name(), "FormDataPart的name不能为空");
                            if (part.file() != null) {
                                retryable = false;
                                hasFile = true;
                                var fileName = StringUtils.isEmpty(part.value()) ? part.file().getName() : part.value();
                                var fileType = part.type() == null ? MediaType.parse(MimeType.APPLICATION_OCTET_STREAM_VALUE) : part.type();
                                builder.addFormDataPart(part.name(), fileName, RequestBody.create(part.file(), fileType));
                            } else {
                                builder.addFormDataPart(part.name(), part.value());
                            }
                        }
                    });
                    requestBody = builder.build();
                    break;
                case JSON:
                    String bodyStr;
                    if (body.value instanceof String) {
                        bodyStr = (String) body.value;
                    } else {
                        bodyStr = JsonUtils.serialize(body.value);
                    }
                    // 不转成ByteString的话okhttp会自动在Content-Type:application/json后面加上 ;charset=utf-8，导致有些服务器无法正确解析请求
                    ByteString byteString = ByteString.encodeUtf8(bodyStr == null ? "" : bodyStr);
                    requestBody = RequestBody.create(byteString, MediaType.parse(MimeType.APPLICATION_JSON_VALUE));
                    break;
                case XML:
                    requestBody = RequestBody.create((String) body.value, MediaType.parse(MimeType.APPLICATION_XML_VALUE));
                    break;
                case RAW:
                    requestBody = RequestBody.create(ByteString.of((byte[]) body.value), body.contentType);
                    break;
                default:
                    break;
            }
        }
        requestBuilder.url(urlBuilder.build()).method(apiConfig.getMethod().name(), requestBody);
        request = requestBuilder.build();
        return request;
    }

    /**
     * 请求并返回HttpResponse，采用接口配置的JsonPath和期望值进行判定
     * 此方法没有自动重推功能，需要手工处理
     *
     * @return HttpResponse
     */
    public String execute() {
        return execute(null, true);
    }

    /**
     * 发起直连请求并返回原始响应（状态码、响应头、响应体字节与文本），仅直连请求可用
     * 不记录外发日志；非2xx不抛异常，由调用方自行判定；网络异常抛HttpRequestException
     *
     * @return 原始响应结果
     */
    public HttpResult executeResult() {
        assertDirect("executeResult");
        checkReadOnlyLogin();
        getRequest();
        log.debug("开始直连请求,url:{},method:{}", request.url(), apiConfig.getMethod());
        try (var response = client.newCall(request).execute()) {
            var responseBody = response.body();
            var bytes = readBodyLimited(responseBody);
            var contentType = responseBody == null ? null : responseBody.contentType();
            var charset = contentType == null || contentType.charset() == null
                    ? StandardCharsets.UTF_8 : contentType.charset();
            resultOk = response.isSuccessful();
            return new HttpResult(response.code(), response.headers().toMultimap(), bytes, new String(bytes, charset));
        } catch (IOException e) {
            log.error("直连请求异常,url:{},异常信息:{}", request.url(), e.getMessage());
            throw new HttpRequestException("请求异常：" + e.getMessage());
        }
    }

    /**
     * 请求并返回HttpResponse，采用指定的结果分析器，若结果分析器为null则采用接口配置的JsonPath和期望值进行判定
     * 若JsonPath和期望值没有配置则会报异常
     * 此方法没有自动重推功能，需要手工处理
     *
     * @param analyzer 结果分析器
     * @param finish   是否完成请求（用于自动重推的场景，正常都是true）
     * @return HttpResponse里的body内容（String）
     */
    public String execute(HttpResultAnalyzer analyzer, boolean finish) {
        checkReadOnlyLogin();
        if (!direct && analyzer == null && StringUtils.isEmpty(apiConfig.getResultAnalyzer())) {
            throw new ArgumentException("接口未配置结果分析");
        }
        getRequest();
        TimeInterval timer = DateUtil.timer();
        log.debug("开始请求,接口编码:{},日志ID:{},url:{}", apiConfig.getCode(), logId(), request.url());
        LocalDateTime time = LocalDateTime.now();
        okhttp3.Response response = null;
        String result = null;
        try (var res = client.newCall(request).execute()) {
            response = res;
            var responseBody = response.body();
            var charset = responseBody == null || responseBody.contentType() == null
                    || responseBody.contentType().charset() == null
                    ? StandardCharsets.UTF_8 : responseBody.contentType().charset();
            result = new String(readBodyLimited(responseBody), charset);
        } catch (Exception e) {
            log.error("请求异常,接口编码:{},日志ID:{},url:{},异常信息:{}", apiConfig.getCode(), logId(), request.url(), e.getMessage());
        } finally {
            log2db(time, response, result, timer.interval(), analyzer, finish);
        }
        return result;
    }

    /**
     * 限长读取响应体：先按 Content-Length 预检，再边读边计数，超限立即报错并中止读取，避免大响应打爆堆
     *
     * @param responseBody 响应体
     * @return 响应体字节
     * @throws IOException 读取异常（含超过大小上限）
     */
    @NonNull
    private static byte[] readBodyLimited(@Nullable ResponseBody responseBody) throws IOException {
        if (responseBody == null) {
            return new byte[0];
        }
        long limit = cfgMaxResponseBytes();
        long contentLength = responseBody.contentLength();
        if (contentLength > limit) {
            throw new HttpRequestException("响应体过大[" + contentLength + "字节]，超过上限[" + limit + "字节]");
        }
        int initialSize = (int) Math.min(Math.max(contentLength, 1024L), Math.min(limit, 1L << 20));
        try (var in = responseBody.byteStream();
             var out = new ByteArrayOutputStream(initialSize)) {
            var buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw new HttpRequestException("响应体超过上限[" + limit + "字节]，已中止读取");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    /**
     * 读取默认客户端整体超时（秒），未配置时取30秒，0表示不限制
     *
     * @return 整体超时秒数
     */
    private static int cfgCallTimeoutSeconds() {
        try {
            int value = Solon.cfg().getInt(ConfigKey.HTTP_CALL_TIMEOUT_SECONDS, DEFAULT_CALL_TIMEOUT_SECONDS);
            return Math.max(value, 0);
        } catch (Throwable _) {
            return DEFAULT_CALL_TIMEOUT_SECONDS;
        }
    }

    /**
     * 读取响应体大小上限（字节），未配置或配置非正数时取10MB
     *
     * @return 响应体大小上限
     */
    private static long cfgMaxResponseBytes() {
        try {
            long value = Solon.cfg().getLong(ConfigKey.HTTP_MAX_RESPONSE_BYTES, DEFAULT_MAX_RESPONSE_BYTES);
            return value > 0 ? value : DEFAULT_MAX_RESPONSE_BYTES;
        } catch (Throwable _) {
            return DEFAULT_MAX_RESPONSE_BYTES;
        }
    }

    /**
     * 校验只读登录类型，直连请求在非Solon容器环境（如纯单元测试）中跳过，避免工具类无法独立使用
     */
    private void checkReadOnlyLogin() {
        if (!direct) {
            AuthSupport.checkReadOnlyLoginType();
            return;
        }
        try {
            AuthSupport.checkReadOnlyLoginType();
        } catch (LinkageError e) {
            log.warn("AuthUtils未初始化（非Solon容器环境），直连请求跳过只读登录校验");
        }
    }

    /**
     * 请求并将结果转换为指定的实体对象
     * 日志记录时采用接口配置的JsonPath和期望值进行分析，若未配置则会报异常
     * 直连请求按HTTP状态码2xx判定，判定失败时返回null
     * 此方法没有自动重推功能，需要手工处理
     *
     * @param clazz 实体类型
     * @param <T>   泛型实体
     * @return http接口结果转换的实体，直连请求判定失败时返回null
     */
    public <T> T execute(Class<T> clazz) {
        return execute(clazz, null);
    }

    /**
     * 请求并将结果转换为指定的实体对象
     * 日志记录时采用指定的结果分析器对结果进行判定，若结果分析器为null则采用接口配置的JsonPath和期望值，若未配置则报异常
     * 直连请求按HTTP状态码2xx与传入的分析器判定，判定失败时返回null
     * 此方法没有自动重推功能，需要手工处理
     *
     * @param clazz    实体的class
     * @param analyzer 结果分析器
     * @param <T>      泛型实体
     * @return http接口结果转换的实体，直连请求判定失败时返回null
     */
    public <T> T execute(Class<T> clazz, HttpResultAnalyzer analyzer) {
        try {
            var result = execute(analyzer, true);
            // 直连请求按判定结果决定是否返回，避免把错误响应体反序列化成实体
            if (direct && !resultOk) {
                return null;
            }
            if (StringUtils.isNotEmpty(result)) {
                try {
                    T t = JsonUtils.deserialize(result, clazz);
                    if (t != null) {
                        return t;
                    }
                    log.error("接口编码:{},日志ID:{},Http请求转实体的结果为null：{}", apiConfig.getCode(), logId(), result);
                } catch (Throwable e) {
                    log.error("接口编码:{},日志ID:{},Http请求结果转实体失败", apiConfig.getCode(), logId(), e);
                }
            }
            return null;
        } catch (Throwable e) {
            if (e instanceof BusinessException) {
                throw e;
            }
            log.error("接口编码:{},日志ID:{},Http请求失败", apiConfig.getCode(), logId(), e);
            return null;
        }
    }

    public boolean executeSuccess() {
        execute(null, true);
        return resultOk;
    }

    public boolean executeSuccess(HttpResultAnalyzer analyzer) {
        execute(analyzer, true);
        return resultOk;
    }

    /**
     * 请求并将结果转换为指定的实体对象，若为null则抛出异常
     * 日志记录时采用指定的结果分析器对结果进行判定
     * 此方法没有自动重推功能，需要手工处理
     *
     * @param clazz    实体类型
     * @param analyzer 结果分析器
     * @param <T>      泛型实体
     * @return http接口结果转换的实体
     */
    public <T> T executeNotNull(Class<T> clazz, HttpResultAnalyzer analyzer) {
        T t = execute(clazz, analyzer);
        if (t == null) {
            throw new HttpRequestException(StrUtil.format("接口编码：{},url:{},日志ID:{}", apiConfig.getCode(), request.url(), logId()));
        }
        return t;
    }

    /**
     * 异步自动调用接口并重试（若异常），结果分析采用接口配置的JsonPath和期望值，若未配置则会报异常
     * 重试间隔和最大重试次数采用接口配置的，若未配置则使用默认值（间隔120秒，最大重试3次）
     */
    public void executeAsync() {
        executeAsync(null, null, null);
    }

    /**
     * 异步自动调用接口并重试（若异常），采用指定的结果分析器，忽略接口配置的JsonPath和期望值
     * 重试间隔和最大重试次数采用接口配置的，若未配置则使用默认值（间隔120秒，最大重试3次）
     *
     * @param analyzer 结果分析器
     */
    public void executeAsync(HttpResultAnalyzer analyzer) {
        executeAsync(null, null, analyzer);
    }

    /**
     * 异步自动调用接口并重试（若异常），结果分析采用接口配置的JsonPath和期望值，若未配置则会报异常
     *
     * @param interval 重试间隔（秒）
     * @param maxRetry 最大重试次数
     */
    public void executeAsync(Integer interval, Integer maxRetry) {
        executeAsync(interval, maxRetry, null);
    }

    /**
     * 异步自动调用接口并重试（若异常）
     *
     * @param interval 重试间隔（秒）
     * @param maxRetry 最大重试次数
     * @param analyzer 结果分析器
     */
    public void executeAsync(Integer interval, Integer maxRetry, HttpResultAnalyzer analyzer) {
        if (direct) {
            throw new ArgumentException("直连请求不支持异步自动重试");
        }
        if (analyzer == null && StringUtils.isEmpty(apiConfig.getResultAnalyzer())) {
            throw new ArgumentException("接口未配置结果分析");
        }
        // 不为空则覆盖默认的重试间隔
        if (interval != null) {
            this.interval = interval;
        }
        // 不为空则覆盖默认的最大重试次数
        if (maxRetry != null) {
            this.maxRetry = maxRetry;
        }
        var compId = AuthSupport.getCompIdNotNull();
        var userInfo = AuthSupport.getUserInfo();
        ThreadUtils.run(() -> {
            AuthSupport.setCompId(compId);
            try {
                if (userInfo != null) {
                    AuthSupport.setUserInfo(userInfo, false);
                }
                execute(analyzer, this.maxRetry == 0);
                if (!resultOk) {
                    startRetry(analyzer);
                }
            } catch (Throwable e) {
                log.error("接口编码:{},日志ID:{},Http请求失败", apiConfig.getCode(), logId(), e);
            }
            AuthSupport.clear();
        });
    }

    /**
     * 按阈值填写请求日志的请求体：超过阈值转存为独立正文文件并在库中留提示，否则原文入库
     *
     * @param log  请求日志
     * @param time 日志开始时间，决定正文文件的日期目录
     * @param seq  本次尝试序号，决定正文文件名，避免自动重试覆盖历史尝试的正文
     * @param text 请求体原文
     */
    private void fillReqBody(SysReqLogEntity log, LocalDateTime time, int seq, String text) {
        if (text == null) {
            return;
        }
        log.setBodySize(PayloadStore.bytesOf(text));
        if (payloadStore.thresholdHit(text)) {
            Long fileId = payloadStore.write(PayloadStore.LogType.REQ, log.getId(), seq, time,
                    PayloadStore.Field.BODY, text);
            log.setBodyFileId(fileId);
            log.setBodyInPayload(fileId != null);
            log.setBody(PayloadStore.tip("请求体", log.getBodySize(), fileId != null));
        } else {
            log.setBody(text);
        }
    }

    /**
     * 按阈值填写请求日志的响应结果：超过阈值转存为独立正文文件并在库中留提示，否则原文入库
     *
     * @param log  请求日志
     * @param time 日志开始时间，决定正文文件的日期目录
     * @param seq  本次尝试序号，决定正文文件名，避免自动重试覆盖历史尝试的正文
     * @param text 响应结果原文
     */
    private void fillReqResult(SysReqLogEntity log, LocalDateTime time, int seq, String text) {
        if (text == null) {
            return;
        }
        log.setResultSize(PayloadStore.bytesOf(text));
        if (payloadStore.thresholdHit(text)) {
            Long fileId = payloadStore.write(PayloadStore.LogType.REQ, log.getId(), seq, time,
                    PayloadStore.Field.RESULT, text);
            log.setResultFileId(fileId);
            log.setResultInPayload(fileId != null);
            log.setResult(PayloadStore.tip("响应体", log.getResultSize(), fileId != null));
        } else {
            log.setResult(text);
        }
    }

    /**
     * 截取正文前 200 个字符，用于异常提示中定位问题，避免把大正文写入主日志
     *
     * @param text 正文
     * @return 片段
     */
    private static String snippet(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    private void sseLog2db(LocalDateTime time, String body, Long cost, Response response, Long userId) {
        if (!needLog) {
            return;
        }
        if (reqLog == null) {
            reqLog = new SysReqLogEntity();
        }
        try {
            if (!resultOk) {
                log.error("HttpClient请求失败，接口编码:{},日志ID:{},url:{},响应体大小:{}", apiConfig.getCode(),
                        logId(), request.url(), body == null ? 0 : body.length());
            }
            reqLog.setId(logId());
            if (scriptResult != null && scriptResult.length() > 1000) {
                scriptResult = scriptResult.substring(0, 1000);
            }
            reqLog.setScriptResult(scriptResult);
            reqLog.setConfigId(apiConfig.getId());
            reqLog.setCode(apiConfig.getCode());
            reqLog.setName(apiConfig.getName());
            reqLog.setUrl(request.url().toString());
            reqLog.setMethod(apiConfig.getMethod());
            //本次尝试序号先递增，正文文件按该序号命名，保证每次重试的正文互不覆盖
            reqLog.setRetryCount(reqLog.getRetryCount() + 1);
            // request.headers()中的header信息不全，okhttp自动补的header没有，所以默认从networkResponse的request中获取
            if (response != null && response.networkResponse() != null) {
                reqLog.setRequestHeader(response.networkResponse().request().headers().toMultimap());
            } else {
                reqLog.setRequestHeader(request.headers().toMultimap());
            }
            if (hasFile) {
                reqLog.setBody("请求中包含文件，不记录body内容");
            } else {
                var requestBody = requestBodyToString(request.body());
                if (StringUtils.hasGarbage(requestBody)) {
                    log.warn("请求日志[{}]的请求体中有乱码，本次不记录，片段：{}", reqLog.getId(), snippet(requestBody));
                    requestBody = StringUtils.format("请求体中有乱码，本次将不记录，请查看服务器日志文件，根据日志ID[{}]搜索", reqLog.getId());
                }
                fillReqBody(reqLog, time, reqLog.getRetryCount(), requestBody);
            }
            if (StringUtils.hasGarbage(body)) {
                log.warn("请求日志[{}]的响应结果中有乱码，本次不记录，片段：{}", reqLog.getId(), snippet(body));
                body = StringUtils.format("响应结果中有乱码，本次将不记录，请查看服务器日志文件，根据日志ID[{}]搜索", reqLog.getId());
            }
            fillReqResult(reqLog, time, reqLog.getRetryCount(), body);
            reqLog.setResponseHeader(response == null ? null : response.headers().toMultimap());
            reqLog.setHttpStatus(response == null ? null : response.code());
            reqLog.setSuccess(resultOk);
            reqLog.setTime(time);
            reqLog.setCost(cost);
            reqLog.setCompId(AuthSupport.getCompIdNotNull());
            reqLog.setFinish(true);
            reqLog.setUserId(userId);
            apiConfigService.saveLog(reqLog);//新增或更新日志
        } catch (Throwable e) {
            log.error("记录接口日志失败：{}", reqLog, e);
        }
    }

    /**
     * 判定直连请求是否成功：HTTP状态码2xx，若传入结果分析器则还需分析通过
     *
     * @param response 响应，可能为null（网络异常）
     * @param body     响应体，可能为空
     * @param analyzer 结果分析器，可为null（此时仅按状态码判定）
     * @return 是否成功
     */
    private boolean judgeDirect(@Nullable Response response, @Nullable String body, @Nullable HttpResultAnalyzer analyzer) {
        resultOk = false;
        if (response == null || !response.isSuccessful()) {
            return false;
        }
        if (analyzer == null) {
            return true;
        }
        if (StringUtils.isEmpty(body)) {
            log.warn("直连请求结果分析失败，响应体为空,url:{}", request == null ? null : request.url());
            return false;
        }
        try {
            return analyzer.analyze(body);
        } catch (Throwable e) {
            log.error("直连请求结果由分析器分析失败,url:{}", request == null ? null : request.url(), e);
            return false;
        }
    }

    /**
     * 将本次请求记录到日志中
     *
     * @param time     开始请求时间
     * @param body     请求响应
     * @param cost     本次请求耗时（毫秒）
     * @param analyzer 结果分析器
     */
    private void log2db(LocalDateTime time, Response response, String body, Long cost, HttpResultAnalyzer analyzer, boolean finish) {
        if (!needLog) {
            // 直连请求不记录日志，这里只负责判定本次调用是否成功
            if (direct) {
                resultOk = judgeDirect(response, body, analyzer);
            }
            return;
        }
        if (reqLog == null) {
            reqLog = new SysReqLogEntity();
        }
        try {
            // 先假定调用失败
            resultOk = false;
            if (response != null && response.code() == 200 && StringUtils.isNotEmpty(body)) {
                // 若结果分析器不为空则由结果分析器分析
                if (analyzer != null) {
                    try {
                        resultOk = analyzer.analyze(body);
                    } catch (Throwable e) {
                        log.error("接口编码:{},日志ID:{},HttpClient请求结果由分析器分析失败,url:{},result:{}", apiConfig.getCode()
                                , logId(), request.url(), body, e);
                    }
                } else {
                    try {
                        if (StringUtils.isNotEmpty(body)) {
                            String result = null;
                            var jsonPath = apiConfig.getJsonPath();
                            try {
                                if (StringUtils.isNotEmpty(jsonPath)) {
                                    result = JsonUtils.selectStr(body, jsonPath);
                                }
                            } catch (Throwable e) {
                                log.error("接口编码:{},日志ID:{},HttpClient请求结果由JsonPath分析失败,url:{},JsonPath:{},响应body:{}", apiConfig.getCode(), logId(), request.url(), jsonPath, body, e);
                            }
                            var resultAnalyzerCodeSpec = apiConfigService.getResultAnalyzerCodeSpec(apiConfig.getCode());
                            if (resultAnalyzerCodeSpec != null) {
                                var analyzerIdentity = ScriptIdentity.of("sys_api_config",
                                        apiConfig.getId() != null ? apiConfig.getId() : apiConfig.getCode(), "resultAnalyzer");
                                Map<String, Object> context = new HashMap<>();
                                context.put("result", result);
                                context.put("body", body);
                                var expResult = apiConfig.getResultAnalyzer().contains("\n") ?
                                        OpenloomScripts.eval(ScriptScene.API_CONNECTOR, resultAnalyzerCodeSpec, context, apiConfig.getTimeout(), analyzerIdentity) : OpenloomScripts.evalExpression(ScriptScene.API_CONNECTOR, resultAnalyzerCodeSpec, context, apiConfig.getTimeout(), analyzerIdentity);
                                switch (expResult) {
                                    case Boolean expBoolResult -> resultOk = expBoolResult;
                                    case String expStrResult -> resultOk = Boolean.parseBoolean(expStrResult);
                                    case Number expNumResult -> resultOk = expNumResult.intValue() > 0;
                                    default ->
                                            log.error("接口编码:{},日志ID:{},HttpClient请求结果由JsonPath分析失败，期望值的表达式运算结果类型不符合预期：{}", apiConfig.getCode(), logId(), expResult.getClass());
                                }
                                log.debug("JSONPath结果：{}，表达式：{}，运行结果:{}", result, apiConfig.getResultAnalyzer(), expResult);
                            }
                        }
                    } catch (Throwable e) {
                        log.error("接口编码:{},日志ID:{},HttpClient请求结果由ResultAnalyzer分析失败,url:{},result:{}", apiConfig.getCode()
                                , logId(), request.url(), body, e);
                    }
                }
            }
            if (!resultOk) {
                log.error("HttpClient请求失败，接口编码:{},日志ID:{},url:{},状态码：{},响应体大小:{}", apiConfig.getCode(),
                        logId(), request.url(), response == null ? null : response.code(), body == null ? 0 : body.length());
            }
            reqLog.setId(logId());
            if (scriptResult != null && scriptResult.length() > 1000) {
                scriptResult = scriptResult.substring(0, 1000);
            }
            reqLog.setScriptResult(scriptResult);
            reqLog.setConfigId(apiConfig.getId());
            reqLog.setCode(apiConfig.getCode());
            reqLog.setName(apiConfig.getName());
            reqLog.setUrl(request.url().toString());
            reqLog.setMethod(apiConfig.getMethod());
            //本次尝试序号先递增，正文文件按该序号命名，保证每次重试的正文互不覆盖
            reqLog.setRetryCount(reqLog.getRetryCount() + 1);
            reqLog.setRetryable(retryable);
            // request.headers()中的header信息不全，okhttp自动补的header没有，所以默认从networkResponse的request中获取
            if (response != null && response.networkResponse() != null) {
                reqLog.setRequestHeader(response.networkResponse().request().headers().toMultimap());
            } else {
                reqLog.setRequestHeader(request.headers().toMultimap());
            }
            if (hasFile) {
                reqLog.setBody("请求中包含文件，不记录body内容");
            } else {
                var requestBody = requestBodyToString(request.body());
                if (StringUtils.hasGarbage(requestBody)) {
                    log.warn("请求日志[{}]的请求体中有乱码，本次不记录，片段：{}", reqLog.getId(), snippet(requestBody));
                    requestBody = StringUtils.format("请求体中有乱码，本次将不记录，请查看服务器日志文件，根据日志ID[{}]搜索", reqLog.getId());
                }
                fillReqBody(reqLog, time, reqLog.getRetryCount(), requestBody);
                if (StringUtils.hasGarbage(body)) {
                    log.warn("请求日志[{}]的响应结果中有乱码，本次不记录，片段：{}", reqLog.getId(), snippet(body));
                    body = StringUtils.format("响应结果中有乱码，本次将不记录，请查看服务器日志文件，根据日志ID[{}]搜索", reqLog.getId());
                }
            }
            fillReqResult(reqLog, time, reqLog.getRetryCount(), body);
            reqLog.setResponseHeader(response == null ? null : response.headers().toMultimap());
            reqLog.setHttpStatus(response == null ? null : response.code());
            reqLog.setSuccess(resultOk);
            reqLog.setTime(time);
            reqLog.setCost(cost);
            reqLog.setCompId(AuthSupport.getCompIdNotNull());
            reqLog.setFinish(finish || resultOk);
            var userInfo = AuthSupport.getUserInfo();
            reqLog.setUserId(userInfo == null ? null : userInfo.getUserId());
            apiConfigService.saveLog(reqLog);//新增或更新日志
        } catch (Throwable e) {
            log.error("记录接口日志失败：{}", reqLog, e);
        }
    }

    /**
     * 开始重试
     *
     * @param analyzer 结果分析器
     */
    private void startRetry(HttpResultAnalyzer analyzer) {
        if (maxRetry == 0) {//未配置重试，直接返回
            return;
        }
        var compId = AuthSupport.getCompIdNotNull();
        var userInfo = AuthSupport.getUserInfo();
        ThreadUtils.run(() -> {
            try {
                while (retryCount < maxRetry) {
                    retryCount++;
                    log.info("等待第{}次重试中,接口编码:{},日志ID:{}", retryCount, apiConfig.getCode(), logId());
                    try {
                        Thread.sleep(interval * 1000L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.error("重试等待被中断,接口编码:{},日志ID:{}", apiConfig.getCode(), logId());
                        break;
                    }
                    AuthSupport.setCompId(compId);
                    if (userInfo != null) {
                        AuthSupport.setUserInfo(userInfo, false);
                    }
                    log.info("开始第{}次重试,接口编码:{},日志ID:{}", retryCount, apiConfig.getCode(), logId());
                    execute(analyzer, retryCount >= maxRetry);
                    if (resultOk) {
                        log.info("重试成功,接口编码:{},日志ID:{}", apiConfig.getCode(), logId());
                        return;
                    }
                    log.error("重试失败,接口编码:{},日志ID:{}", apiConfig.getCode(), logId());
                }
                if (!resultOk) {
                    log.error("已达最大重试次数[{}],请求失败,接口编码:{},日志ID:{},url:{}", maxRetry, apiConfig.getCode(), logId(), request.url());
                }
            } finally {
                AuthSupport.clear();
            }
        });
    }

    /**
     * 将RequestBody转为String
     *
     * @param requestBody RequestBody
     * @return String
     */
    private String requestBodyToString(RequestBody requestBody) {
        if (requestBody == null) {
            return null;
        }
        try (Buffer buffer = new Buffer()) {
            requestBody.writeTo(buffer);
            return buffer.readUtf8();
        } catch (IOException e) {
            // 处理异常
            return "failed to convert RequestBody to String";
        }
    }

    /**
     * 将Headers转为Map<String, List<String>>格式的String
     *
     * @param headers Headers
     * @return Map<String, List < String>>格式的String
     */
    private String headersToString(Headers headers, int maxLength) {
        if (headers == null) {
            return null;
        }
        Map<String, List<String>> result = new HashMap<>();
        int headersLength = headers.size();
        for (int i = 0; i < headersLength; i++) {
            var name = headers.name(i);
            var value = headers.value(i);
            if (result.containsKey(name)) {
                result.get(name).add(value);
            } else {
                List<String> list = new ArrayList<>();
                list.add(value);
                result.put(name, list);
            }
        }
        var str = JsonUtils.serialize(result);
        return (str == null || str.length() <= maxLength) ? str : str.substring(0, maxLength);
    }
}
