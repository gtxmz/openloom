package com.openloom.core.interceptor;

import com.openloom.common.exception.PermissionException;
import com.openloom.core.annotation.auth.Admin;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;

public class AdminInterceptor implements Interceptor {
    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        //获取方法上的@Admin注解
        var adminAnno = inv.method().getAnnotation(Admin.class);
        //若没有获取到则尝试获取类上的@Admin注解
        if (adminAnno == null) {
            adminAnno = inv.getTargetClz().getAnnotation(Admin.class);
        }
        if (adminAnno != null) {
            var userInfo = AuthSupport.getUserInfoNotNull();
            if (!userInfo.isCompAdmin()) {
                throw new PermissionException("需要管理员权限");
            }
        }
        //没有注解或注解未生效则放行
        return inv.invoke();
    }
}
