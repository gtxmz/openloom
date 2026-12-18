package com.openloom.core.service.impl.auth;

import com.openloom.common.constant.Constants;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 受限待办跳转地址校验钉子（AuthService.resolveTodoRedirect）：PC 业务表单页与移动端流程表单页均放行，
 * 站外地址与非白名单路由回落登录页，防止开放重定向。
 */
class AuthTodoRedirectTest {

    @Test
    void pcRouteAllowed() throws Exception {
        var redirect = "/#/bizForm?instanceId=1001";
        assertEquals(redirect, resolve(redirect));
    }

    @Test
    void mobileRouteAllowed() throws Exception {
        var redirect = "/#/mobileFlowForm?instanceId=1001";
        assertEquals(redirect, resolve(redirect));
    }

    @Test
    void otherHashRouteRejected() throws Exception {
        assertEquals(Constants.LOGIN_URL, resolve("/#/sysSetting"));
    }

    @Test
    void protocolRelativeUrlRejected() throws Exception {
        assertEquals(Constants.LOGIN_URL, resolve("//evil.example.com/#/bizForm"));
    }

    @Test
    void absoluteUrlRejected() throws Exception {
        assertEquals(Constants.LOGIN_URL, resolve("http://evil.example.com/#/bizForm"));
    }

    @Test
    void emptyRedirectFallsBackToLogin() throws Exception {
        assertEquals(Constants.LOGIN_URL, resolve(null));
        assertEquals(Constants.LOGIN_URL, resolve(""));
    }

    /**
     * 反射调用私有方法 resolveTodoRedirect（纯逻辑，不依赖容器与数据源）
     *
     * @param redirect 待校验地址
     * @return 校验后的地址
     * @throws Exception 反射调用失败
     */
    private static String resolve(String redirect) throws Exception {
        var service = UnsafeAllocator.allocate(AuthService.class);
        var method = AuthService.class.getDeclaredMethod("resolveTodoRedirect", String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, redirect);
    }
}
