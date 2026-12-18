package com.openloom.core.interceptor;

import com.openloom.common.exception.PermissionException;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;

public class SuperAdminInterceptor implements Interceptor {
    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        //获取方法上的@SuperAdmin注解
        var superAdminAnno = inv.method().getAnnotation(SuperAdmin.class);
        //若没有获取到则尝试获取类上的@SuperAdmin注解
        if (superAdminAnno == null) {
            superAdminAnno = inv.getTargetClz().getAnnotation(SuperAdmin.class);
        }
        if (superAdminAnno != null) {
            var userInfo = AuthSupport.getUserInfoNotNull();
            if (!userInfo.isSuperAdmin()) {
                throw new PermissionException("需要超管权限");
            }
        }
        //没有注解或注解未生效则放行
        return inv.invoke();
    }
}
