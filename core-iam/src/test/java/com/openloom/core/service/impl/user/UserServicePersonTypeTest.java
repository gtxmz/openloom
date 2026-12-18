package com.openloom.core.service.impl.user;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserDTO;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 人员类型归一化、域用户约束与登录密码边界的钉子。
 *
 * <p>钉住三条既有口径：空值与空白串按缺省值归一（新增默认内部员工、更新沿用库值）；
 * 仅内部员工可设置为域用户；非内部员工必须已有登录密码（域用户密码存于LDAP）。
 * 三个方法均为纯逻辑，{@link UnsafeAllocator} 绕过 BaseService 构造器即可直接调用。</p>
 */
class UserServicePersonTypeTest {

    @Test
    void blankPersonTypeFallsBackToDefault() throws Exception {
        var service = UnsafeAllocator.allocate(UserService.class);
        assertEquals(SysUserEntity.PERSON_TYPE_INTERNAL, invoke(service, "normalizePersonType",
                new Class<?>[]{String.class, String.class}, new Object[]{null, SysUserEntity.PERSON_TYPE_INTERNAL}));
        assertEquals(SysUserEntity.PERSON_TYPE_INTERNAL, invoke(service, "normalizePersonType",
                new Class<?>[]{String.class, String.class}, new Object[]{"", SysUserEntity.PERSON_TYPE_INTERNAL}));
        assertEquals(SysUserEntity.PERSON_TYPE_INTERNAL, invoke(service, "normalizePersonType",
                new Class<?>[]{String.class, String.class}, new Object[]{"  ", SysUserEntity.PERSON_TYPE_INTERNAL}));
        assertEquals("EXTERNAL", invoke(service, "normalizePersonType",
                new Class<?>[]{String.class, String.class}, new Object[]{"EXTERNAL", SysUserEntity.PERSON_TYPE_INTERNAL}));
    }

    @Test
    void nonInternalWithAdUserRejected() throws Exception {
        var service = UnsafeAllocator.allocate(UserService.class);
        var error = assertThrows(ArgumentException.class, () -> invoke(service, "checkPersonTypeAdUser",
                new Class<?>[]{String.class, Boolean.class}, new Object[]{"EXTERNAL", true}));
        assertEquals("仅内部员工可设置为域用户", error.getMessage());
    }

    @Test
    void nonInternalWithoutAdUserAccepted() throws Exception {
        var service = UnsafeAllocator.allocate(UserService.class);
        invoke(service, "checkPersonTypeAdUser", new Class<?>[]{String.class, Boolean.class}, new Object[]{"EXTERNAL", false});
        invoke(service, "checkPersonTypeAdUser", new Class<?>[]{String.class, Boolean.class}, new Object[]{"EXTERNAL", null});
        invoke(service, "checkPersonTypeAdUser", new Class<?>[]{String.class, Boolean.class},
                new Object[]{SysUserEntity.PERSON_TYPE_INTERNAL, true});
    }

    @Test
    void nonInternalWithoutPasswordRejected() throws Exception {
        var service = UnsafeAllocator.allocate(UserService.class);
        var error = assertThrows(ArgumentException.class, () -> invoke(service, "checkPersonTypePassword",
                new Class<?>[]{String.class, String.class, String.class, String.class},
                new Object[]{"EXTERNAL", null, null, "zhangsan"}));
        assertEquals("用户[zhangsan]非内部员工必须设置登录密码", error.getMessage());
    }

    @Test
    void nonInternalWithNewPasswordAccepted() throws Exception {
        var service = UnsafeAllocator.allocate(UserService.class);
        invoke(service, "checkPersonTypePassword", new Class<?>[]{String.class, String.class, String.class, String.class},
                new Object[]{"EXTERNAL", null, "cipher", "zhangsan"});
        invoke(service, "checkPersonTypePassword", new Class<?>[]{String.class, String.class, String.class, String.class},
                new Object[]{"EXTERNAL", "stored", null, "zhangsan"});
        // 内部员工不要求已有密码（域用户密码存于LDAP）
        invoke(service, "checkPersonTypePassword", new Class<?>[]{String.class, String.class, String.class, String.class},
                new Object[]{SysUserEntity.PERSON_TYPE_INTERNAL, null, null, "zhangsan"});
    }

    @Test
    void dtoCarriesPersonTypeToEntity() {
        var dto = new SysUserDTO();
        // 预先指定id，避免 toEntity 走雪花ID生成（单测无容器）
        dto.setId(1L);
        dto.setPersonType("EXTERNAL");
        assertEquals("EXTERNAL", dto.toEntity().getPersonType());
        var empty = new SysUserDTO();
        empty.setId(2L);
        assertNull(empty.toEntity().getPersonType());
    }

    /**
     * 反射调用被测私有方法
     *
     * @param target     被测实例
     * @param name       方法名
     * @param paramTypes 参数类型
     * @param args       实参
     * @return 方法返回值
     * @throws Exception 方法不存在或调用失败
     */
    private static Object invoke(Object target, String name, Class<?>[] paramTypes, Object[] args) throws Exception {
        var method = findMethod(UserService.class, name, paramTypes);
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            //业务异常原样抛出，供断言直接匹配 ArgumentException
            if (e.getCause() instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw e;
        }
    }

    /**
     * 沿类继承链查找方法（被测方法可能在父类）
     *
     * @param clazz      起点类
     * @param name       方法名
     * @param paramTypes 参数类型
     * @return 已开放访问的方法
     * @throws NoSuchMethodException 方法不存在
     */
    private static Method findMethod(Class<?> clazz, String name, Class<?>[] paramTypes) throws NoSuchMethodException {
        for (var current = clazz; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                var method = current.getDeclaredMethod(name, paramTypes);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException(name);
    }
}
