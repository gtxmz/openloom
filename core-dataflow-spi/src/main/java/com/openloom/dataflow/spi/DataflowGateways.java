package com.openloom.dataflow.spi;

/**
 * 数据流宿主能力网关持有者：宿主（core）启动时注册，引擎运行时读取。
 * <p>未注册即使用视为装配错误，直接抛出以暴露启动期缺陷。</p>
 *
 * @since 0.0.1
 */
public final class DataflowGateways {
    /**
     * HTTP 网关
     */
    private static volatile DataflowHttpGateway http;
    /**
     * 身份网关
     */
    private static volatile DataflowIdentityGateway identity;

    /**
     * 工具类私有构造
     */
    private DataflowGateways() {
    }

    /**
     * 获取 HTTP 网关
     *
     * @return HTTP 网关
     */
    public static DataflowHttpGateway http() {
        DataflowHttpGateway gateway = http;
        if (gateway == null) {
            throw new IllegalStateException("DataflowHttpGateway 未注册：宿主启动时应完成装配");
        }
        return gateway;
    }

    /**
     * 注册 HTTP 网关
     *
     * @param gateway HTTP 网关
     */
    public static void http(DataflowHttpGateway gateway) {
        http = gateway;
    }

    /**
     * 获取身份网关
     *
     * @return 身份网关
     */
    public static DataflowIdentityGateway identity() {
        DataflowIdentityGateway gateway = identity;
        if (gateway == null) {
            throw new IllegalStateException("DataflowIdentityGateway 未注册：宿主启动时应完成装配");
        }
        return gateway;
    }

    /**
     * 注册身份网关
     *
     * @param gateway 身份网关
     */
    public static void identity(DataflowIdentityGateway gateway) {
        identity = gateway;
    }
}
