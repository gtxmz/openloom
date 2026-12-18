package com.openloom.core.service.impl.dataflow;

import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.dataflow.spi.DataflowHttpGateway;
import com.openloom.dataflow.spi.DataflowHttpRequest;

/**
 * HTTP 网关实现：直接委托平台 {@link HttpSupport}，保证数据流外发与其他业务共用同一套客户端、日志与只读校验。
 *
 * @since 0.0.1
 */
public class DataflowHttpGatewayImpl implements DataflowHttpGateway {
    @Override
    public DataflowHttpRequest get(String url) {
        return HttpSupport.get(url);
    }

    @Override
    public DataflowHttpRequest request(String url, HttpMethodEnum method) {
        return HttpSupport.request(url, method);
    }
}
