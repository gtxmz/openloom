package com.openloom.core.interceptor;

import com.openloom.common.annotation.DbLock;
import com.openloom.common.annotation.Lock;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.LockException;
import org.junit.jupiter.api.Test;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranPolicy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁占位符解析回归（@Lock 原行为）与 @DbLock 拦截器运行期兜底校验测试
 */
class LockKeyResolverTest {
    @Test
    void plainTextWithoutPlaceholderReturnedAsIs() {
        assertEquals("biz:order", LockKeyResolver.resolve("biz:order", Map.of(), "@Lock"));
    }

    @Test
    void resolvesSimpleAndNestedPlaceholders() {
        Map<String, Object> args = new HashMap<>();
        args.put("userId", 42L);
        args.put("user", new User(7L, "alice"));
        assertEquals("lock:user:42:alice:7",
                LockKeyResolver.resolve("lock:user:${userId}:${user.name}:${user.id}", args, "@Lock"));
        assertEquals("业务名[42]", LockKeyResolver.resolve("业务名[${userId}]", args, "@DbLock"));
    }

    @Test
    void missingArgumentThrowsArgumentException() {
        ArgumentException error = assertThrows(ArgumentException.class,
                () -> LockKeyResolver.resolve("lock:${missing}", Map.of(), "@Lock"));
        assertTrue(error.getMessage().contains("@Lock注解中引用的参数[missing]在入参中不存在"));
        ArgumentException dbLockError = assertThrows(ArgumentException.class,
                () -> LockKeyResolver.resolve("lock:${missing}", Map.of(), "@DbLock"));
        assertTrue(dbLockError.getMessage().contains("@DbLock注解中引用的参数[missing]在入参中不存在"));
    }

    @Test
    void nullPlaceholderResultThrowsArgumentException() {
        Map<String, Object> args = new HashMap<>();
        args.put("userId", null);
        ArgumentException error = assertThrows(ArgumentException.class,
                () -> LockKeyResolver.resolve("lock:${userId}", args, "@Lock"));
        assertTrue(error.getMessage().contains("@Lock注解key中的占位符[${userId}]解析结果为null"));
    }

    @Test
    void runtimeValidationAcceptsValidMethod() throws Exception {
        invokeValidate(Sample.class.getMethod("valid"));
    }

    @Test
    void runtimeValidationRejectsLockCoexistence() throws Exception {
        LockException methodLock = assertValidationError(Sample.class.getMethod("bothLock"), LockException.class);
        assertTrue(methodLock.getMessage().contains("不能与@Lock同时使用"));
        LockException classLock = assertValidationError(ClassLockSample.class.getMethod("run"), LockException.class);
        assertTrue(classLock.getMessage().contains("不能与@Lock同时使用"));
    }

    @Test
    void runtimeValidationRejectsForbiddenTransactionPolicy() throws Exception {
        LockException error = assertValidationError(TranSample.class.getMethod("requiresNew"), LockException.class);
        assertTrue(error.getMessage().contains("传播策略"));
        LockException classError = assertValidationError(TranClassSample.class.getMethod("run"), LockException.class);
        assertTrue(classError.getMessage().contains("传播策略"));
    }

    @Test
    void runtimeValidationRejectsBlankValue() throws Exception {
        BusinessException error = assertValidationError(BlankSample.class.getMethod("run"), BusinessException.class);
        assertInstanceOf(BusinessException.class, error);
        assertTrue(error.getMessage().contains("未设置value"));
    }

    private static <T extends Throwable> T assertValidationError(Method method, Class<T> expectedType) {
        InvocationTargetException wrapper = assertThrows(InvocationTargetException.class,
                () -> invokeValidateRaw(method));
        Throwable cause = wrapper.getCause();
        assertInstanceOf(expectedType, cause);
        return expectedType.cast(cause);
    }

    private static void invokeValidate(Method method) throws Exception {
        invokeValidateRaw(method);
    }

    private static void invokeValidateRaw(Method method) throws Exception {
        DbLockInterceptor interceptor = new DbLockInterceptor();
        Method validate = DbLockInterceptor.class.getDeclaredMethod("validate", Class.class, Method.class, DbLock.class);
        validate.setAccessible(true);
        try {
            validate.invoke(interceptor, method.getDeclaringClass(), method, method.getAnnotation(DbLock.class));
        } catch (InvocationTargetException e) {
            throw e;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unused")
    public static class User {
        private final Long id;
        private final String name;

        public User(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        public Long getId() {
            return id;
        }

        public String getName() {
            return name;
        }
    }

    public static class Sample {
        @DbLock("biz:edit:${id}")
        public void valid() {
        }

        @DbLock("biz:edit")
        @Lock("biz:edit")
        public void bothLock() {
        }
    }

    @Lock("class:biz")
    public static class ClassLockSample {
        @DbLock("biz:edit")
        public void run() {
        }
    }

    public static class TranSample {
        @DbLock("biz:edit")
        @Transaction(policy = TranPolicy.requires_new)
        public void requiresNew() {
        }
    }

    @Transaction(policy = TranPolicy.never)
    public static class TranClassSample {
        @DbLock("biz:edit")
        public void run() {
        }
    }

    public static class BlankSample {
        @DbLock(" ")
        public void run() {
        }
    }
}
