package com.openloom.dataflow.spi;

import com.openloom.core.kernel.security.UserInfo;

/**
 * 身份上下文网关：数据流节点线程绑定/清理触发身份的唯一通道。
 * <p>实现方（core）负责写入登录态；引擎只传快照，不感知认证实现。</p>
 *
 * @since 0.0.1
 */
public interface DataflowIdentityGateway {
    /**
     * 捕获当前线程的用户信息快照
     *
     * @return 用户信息；无登录态时为 null
     */
    UserInfo captureUser();

    /**
     * 将触发身份绑定到当前线程
     *
     * @param operatorId 操作人ID，可空
     * @param compId     公司ID，可空
     * @param userInfo   用户信息快照，可空
     */
    void bind(Long operatorId, Long compId, UserInfo userInfo);

    /**
     * 清理当前线程的身份上下文
     */
    void clear();
}
