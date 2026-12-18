package com.openloom.core.interceptor;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.lock.LocalLockSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;
import org.slf4j.MDC;

import java.util.concurrent.TimeUnit;

/**
 * 锁注解@Lock的AOP拦截实现
 */
@XSlf4j
public class LockInterceptor implements Interceptor {
    private ILockService lockService;

    public LockInterceptor() {
        BeanUtils.getBeanAsync(ILockService.class, service -> {
            lockService = service;
        });
    }

    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        //获取方法上的@Lock注解
        boolean fromMethod = true;
        Lock lockAnno = inv.method().getAnnotation(Lock.class);
        //若没有获取到则尝试获取类上的@Lock注解
        if (lockAnno == null) {
            fromMethod = false;
            lockAnno = inv.getTargetClz().getAnnotation(Lock.class);
        }
        if (lockAnno != null) {
            String key = lockAnno.value();
            if (StringUtils.isNotEmpty(key)) {
                //处理key中的变量,例如 lock:user:${userId}，则从函数入参查找userId的变量
                String newKey = LockKeyResolver.resolve(key, inv.argsAsMap(), "@Lock");
                log.debug("进入@Lock注解的类或方法中,type={},原始key={},处理后的key={},traceId={}", lockAnno.type(), key, newKey, MDC.get("TRACE_ID"));
                Object result;
                if (lockAnno.distributed()) {
                    result = lockService.tryLock(newKey, lockAnno.name(), lockAnno.type(), lockAnno.time(), TimeUnit.SECONDS, inv::invoke);
                } else {
                    result = LocalLockSupport.tryLock(newKey, lockAnno.name(), lockAnno.type(), lockAnno.time(), TimeUnit.SECONDS, inv::invoke);
                }
                log.debug("退出@Lock注解的类或方法,原始key={},处理后的key={},traceId={}", key, newKey, MDC.get("TRACE_ID"));
                return result;
            } else {
                String msg;
                if (fromMethod) {
                    msg = "方法:" + inv.getTargetClz().getName() + "." + inv.method().getMethod().getName() + "上的@Lock注解未设置value";
                } else {
                    msg = "类:" + inv.getTargetClz().getName() + "上的@Lock注解未设置value";
                }
                throw new BusinessException(msg);
            }
        }
        //没有注解或注解未生效则放行
        return inv.invoke();
    }
}
