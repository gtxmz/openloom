package com.openloom.dataflow.spi;

import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.core.utils.FormDataPart;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 数据处理流可用的 HTTP 请求入口（链式配置后执行）。
 * <p>由宿主（core）实现并注册到 {@link DataflowGateways}，数据流引擎不直接依赖宿主 HTTP 工具，
 * 保证 core-dataflow-engine 可脱离 core 编译与测试。</p>
 *
 * @since 0.0.1
 */
public interface DataflowHttpRequest {
    /**
     * 设置请求头（覆盖同名）
     *
     * @param key   头名
     * @param value 头值
     * @return 当前请求
     */
    DataflowHttpRequest header(String key, String value);

    /**
     * 追加请求头（同名不覆盖）
     *
     * @param key   头名
     * @param value 头值
     * @return 当前请求
     */
    DataflowHttpRequest addHead(String key, String value);

    /**
     * 追加查询参数
     *
     * @param key   参数名
     * @param value 参数值
     * @return 当前请求
     */
    DataflowHttpRequest addQueryParam(String key, String value);

    /**
     * 表单请求体
     *
     * @param form 表单键值
     * @return 当前请求
     */
    DataflowHttpRequest formBody(Map<String, String> form);

    /**
     * 多段表单请求体（含文件）
     *
     * @param data 表单分段
     * @return 当前请求
     */
    DataflowHttpRequest multipartFormBody(List<FormDataPart> data);

    /**
     * JSON 请求体
     *
     * @param data 任意可序列化对象
     * @return 当前请求
     */
    DataflowHttpRequest jsonBody(Object data);

    /**
     * XML 请求体
     *
     * @param data XML 文本
     * @return 当前请求
     */
    DataflowHttpRequest xmlBody(String data);

    /**
     * 原始请求体
     *
     * @param data        字节内容
     * @param contentType 内容类型
     * @return 当前请求
     */
    DataflowHttpRequest rawBody(byte[] data, MediaType contentType);

    /**
     * 指定客户端（复用连接池与拦截器）
     *
     * @param client OkHttp 客户端
     * @return 当前请求
     */
    DataflowHttpRequest client(OkHttpClient client);

    /**
     * 在默认客户端基础上定制（超时等）
     *
     * @param customizer 客户端构造器定制
     * @return 当前请求
     */
    DataflowHttpRequest client(Consumer<OkHttpClient.Builder> customizer);

    /**
     * 同步执行并返回结果
     *
     * @return 响应结果
     */
    HttpResult executeResult();
}
