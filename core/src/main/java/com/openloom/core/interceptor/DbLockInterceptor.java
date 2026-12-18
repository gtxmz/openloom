package com.openloom.core.interceptor;

import com.openloom.common.annotation.DbLock;
import com.openloom.common.annotation.Lock;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.LockException;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.lock.IDbLockService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranPolicy;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

/**
 * 数据库行锁注解@DbLock的AOP拦截实现：解析占位符、运行期兜底校验后委托给 IDbLockService 在事务内加行锁
 */
@XSlf4j
public class DbLockInterceptor implements Interceptor {
    /**
     * 业务名长度上限（对应锁表 business_name 字段长度）
     */
    private static final int MAX_NAME_LENGTH = 128;

    /**
     * 与行锁依赖的当前事务冲突的事务传播策略
     */
    private static final Set<TranPolicy> FORBIDDEN_POLICIES =
            Set.of(TranPolicy.requires_new, TranPolicy.not_supported, TranPolicy.never);

    private volatile IDbLockService dbLockService;

    public DbLockInterceptor() {
        try {
            BeanUtils.getBeanAsync(IDbLockService.class, service -> dbLockService = service);
        } catch (RuntimeException e) {
            log.warn("异步获取数据库行锁服务失败，调用时再同步获取:{}", e.getMessage());
        }
    }

    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        DbLock dbLock = inv.method().getAnnotation(DbLock.class);
        if (dbLock == null) {
            return inv.invoke();
        }
        Class<?> targetClz = inv.getTargetClz();
        Method method = inv.method().getMethod();
        validate(targetClz, method, dbLock);
        String key = dbLock.value();
        Map<String, Object> args = inv.argsAsMap();
        String newKey = LockKeyResolver.resolve(key, args, "@DbLock");
        String name = LockKeyResolver.resolve(dbLock.name(), args, "@DbLock");
        if (name != null && name.length() > MAX_NAME_LENGTH) {
            throw new LockException("@DbLock注解解析后的name长度不能超过" + MAX_NAME_LENGTH + "，实际为" + name.length());
        }
        log.debug("进入@DbLock注解方法[{}.{}],原始key={},处理后的key={}", targetClz.getName(), method.getName(), key, newKey);
        try {
            return getDbLockService().execute(newKey, name, dbLock.time(), () -> {
                try {
                    return inv.invoke();
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable e) {
                    //Supplier 不允许 checked 异常：包装为 RuntimeException 触发事务回滚，外层再还原抛出
                    throw new CheckedInvocationException(e);
                }
            });
        } catch (CheckedInvocationException e) {
            throw e.getCause();
        }
    }

    /**
     * 运行期兜底校验：绕过编译期处理器（如外部插件 jar）时同样拒绝误用
     */
    private void validate(Class<?> targetClz, Method method, DbLock dbLock) {
        String methodRef = targetClz.getName() + "." + method.getName();
        if (method.getAnnotation(Lock.class) != null || targetClz.getAnnotation(Lock.class) != null) {
            throw new LockException("@DbLock不能与@Lock同时使用：" + methodRef);
        }
        Transaction transaction = method.getAnnotation(Transaction.class);
        if (transaction == null) {
            transaction = targetClz.getAnnotation(Transaction.class);
        }
        if (transaction != null && FORBIDDEN_POLICIES.contains(transaction.policy())) {
            throw new LockException("@DbLock与@Transaction传播策略" + transaction.policy() + "冲突：" + methodRef);
        }
        if (StringUtils.isEmpty(dbLock.value()) || dbLock.value().isBlank()) {
            throw new BusinessException("方法:" + methodRef + "上的@DbLock注解未设置value");
        }
    }

    private IDbLockService getDbLockService() {
        IDbLockService service = dbLockService;
        if (service == null) {
            service = BeanUtils.getBean(IDbLockService.class);
            dbLockService = service;
        }
        if (service == null) {
            throw new LockException("未找到数据库行锁服务[IDbLockService]");
        }
        return service;
    }

    /**
     * 承载被包装的 checked 异常，避免伪造成业务异常类型
     */
    private static final class CheckedInvocationException extends RuntimeException {
        private CheckedInvocationException(Throwable cause) {
            super(cause);
        }
    }
}
