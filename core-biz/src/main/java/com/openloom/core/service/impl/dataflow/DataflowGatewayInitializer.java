package com.openloom.core.service.impl.dataflow;

import com.openloom.dataflow.spi.DataflowGateways;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;

/**
 * 数据流宿主能力装配：启动时把 HTTP/身份网关注册给 {@link DataflowGateways}。
 * <p>core-dataflow-engine 只依赖 core-dataflow-spi 的接口，具体实现由 core 注入，保证拆分后无反向依赖。</p>
 *
 * @since 0.0.1
 */
@Component
public class DataflowGatewayInitializer {
    /**
     * 注册网关实现
     */
    @Init
    public void init() {
        DataflowGateways.http(new DataflowHttpGatewayImpl());
        DataflowGateways.identity(new DataflowIdentityGatewayImpl());
    }
}
