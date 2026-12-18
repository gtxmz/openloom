package com.openloom.core.service.impl.dataflow;

import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.dataflow.spi.DataflowIdentityGateway;

/**
 * 身份网关实现：包装平台登录态工具，数据流引擎仅在节点线程上绑定/清理触发身份。
 *
 * @since 0.0.1
 */
public class DataflowIdentityGatewayImpl implements DataflowIdentityGateway {
    @Override
    public UserInfo captureUser() {
        try {
            return AuthSupport.getUserInfo();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void bind(Long operatorId, Long compId, UserInfo userInfo) {
        if (operatorId != null) {
            AuthSupport.setLoginId(operatorId, LoginType.PC);
        }
        if (compId != null) {
            AuthSupport.setCompId(compId);
        }
        if (userInfo != null) {
            AuthSupport.setUserInfo(userInfo, false);
        }
    }

    @Override
    public void clear() {
        AuthSupport.clear();
    }
}
