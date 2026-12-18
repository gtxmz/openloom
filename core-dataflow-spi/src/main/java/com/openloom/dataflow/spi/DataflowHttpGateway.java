package com.openloom.dataflow.spi;

import com.openloom.common.constant.HttpMethodEnum;

/**
 * HTTP 访问网关：数据流引擎获取请求入口的唯一通道。
 *
 * @since 0.0.1
 */
public interface DataflowHttpGateway {
    /**
     * 获取 GET 请求入口
     *
     * @param url 目标地址
     * @return 请求
     */
    DataflowHttpRequest get(String url);

    /**
     * 按指定方法获取请求入口
     *
     * @param url    目标地址
     * @param method 请求方法
     * @return 请求
     */
    DataflowHttpRequest request(String url, HttpMethodEnum method);
}
