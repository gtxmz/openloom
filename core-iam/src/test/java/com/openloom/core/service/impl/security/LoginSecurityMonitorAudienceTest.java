package com.openloom.core.service.impl.security;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.PasswordUtils;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysPwdHistoryEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.LoginEvent;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.notice.INoticeService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.security.LoginSecurityMonitor;

/**
 * 登录安全告警接收人路由测试。
 *
 * <p>钉住告警投递口径：默认发给当前租户管理员（sys_user.comp_admin=true）；
 * 登录人本人为超管（弱口令）或被锁账号为超管账号（ACCOUNT_LOCK/LOGIN_LOCK）时改发 sys_admin 全表；
 * 历史口令复用告警保持现状（即便登录人为超管也发租户管理员）；
 * 超管账号与租户普通用户撞名时（登录解析 sys_user 优先）告警仍发租户管理员。</p>
 *
 * <p>项目无 Mockito，采用 JDK 动态代理桩 + 反射注入 @Inject 字段 + 反射直调私有方法；
 * 断言落在 noticeService 捕获的 SysNoticeDTO（userIds 与 content）。</p>
 */
class LoginSecurityMonitorAudienceTest {
    /**
     * 超管列表桩的固定返回（sys_admin 全表查询结果）
     */
    private static final List<Long> SUPER_ADMIN_IDS = List.of(9001L, 9002L);
    /**
     * 租户管理员列表桩的固定返回（sys_user.comp_admin=true 查询结果）
     */
    private static final List<Long> TENANT_ADMIN_IDS = List.of(101L, 102L);
    /**
     * 测试用弱口令（自定义字典命中值，未调init()时内置字典为空）
     */
    private static final String WEAK_PWD = "123456";
    /**
     * checkPwdRisk 的方法参数类型
     */
    private static final Class<?>[] CHECK_PWD_RISK_TYPES =
            {Long.class, String.class, String.class, String.class, boolean.class};
    /**
     * onAccountLock/onLoginLock 的方法参数类型
     */
    private static final Class<?>[] LOGIN_EVENT_TYPES = {LoginEvent.class};

    @Test
    void superAdminWeakPwdGoesToAllSuperAdmins() throws Exception {
        var f = fixture(false, false, List.of());
        invoke(f.monitor(), "checkPwdRisk", CHECK_PWD_RISK_TYPES, 8001L, "root", "超管甲", WEAK_PWD, true);
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("命中弱口令字典"));
        assertEquals(NoticeType.MESSAGE, dto.getType());
        assertEquals(SUPER_ADMIN_IDS, dto.getUserIds());
    }

    @Test
    void normalUserWeakPwdStillGoesToTenantAdmins() throws Exception {
        var f = fixture(false, false, List.of());
        invoke(f.monitor(), "checkPwdRisk", CHECK_PWD_RISK_TYPES, 201L, "zhangsan", "张三", WEAK_PWD, false);
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("命中弱口令字典"));
        assertEquals(TENANT_ADMIN_IDS, dto.getUserIds());
    }

    @Test
    void superAdminAccountLockGoesToAllSuperAdmins() throws Exception {
        var f = fixture(true, false, List.of());
        invoke(f.monitor(), "onAccountLock", LOGIN_EVENT_TYPES,
                new LoginEvent(1L, null, LoginEventType.ACCOUNT_LOCK, "root"));
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("账号级累计锁"));
        assertEquals(SUPER_ADMIN_IDS, dto.getUserIds());
    }

    @Test
    void normalAccountLockStillGoesToTenantAdmins() throws Exception {
        var f = fixture(false, false, List.of());
        invoke(f.monitor(), "onAccountLock", LOGIN_EVENT_TYPES,
                new LoginEvent(1L, null, LoginEventType.ACCOUNT_LOCK, "zhangsan"));
        assertEquals(1, f.sent().size());
        assertEquals(TENANT_ADMIN_IDS, f.sent().getFirst().getUserIds());
    }

    @Test
    void sameNameShadowAccountLockStaysWithTenantAdmins() throws Exception {
        // 撞名防护：账号名同时命中 sys_admin 与租户内 sys_user 时，登录解析（sys_user优先）判定为普通用户，告警仍发租户管理员
        var f = fixture(true, true, List.of());
        invoke(f.monitor(), "onAccountLock", LOGIN_EVENT_TYPES,
                new LoginEvent(1L, null, LoginEventType.ACCOUNT_LOCK, "admin"));
        assertEquals(1, f.sent().size());
        assertEquals(TENANT_ADMIN_IDS, f.sent().getFirst().getUserIds());
    }

    @Test
    void superAdminLoginLockGoesToAllSuperAdmins() throws Exception {
        var f = fixture(true, false, List.of());
        invoke(f.monitor(), "onLoginLock", LOGIN_EVENT_TYPES,
                new LoginEvent(1L, null, LoginEventType.LOGIN_LOCK, "root"));
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("已被临时锁定"));
        assertEquals(SUPER_ADMIN_IDS, dto.getUserIds());
    }

    @Test
    void pwdReuseAlertStaysWithTenantAdminsEvenForSuperAdmin() throws Exception {
        // 历史口令复用告警保持现状：即便登录人是超管也发租户管理员（设密环节由checkPwdRepeat源头拦截）
        var plainPwd = "Str0ng!Pwd#7";
        var history = new SysPwdHistoryEntity();
        history.setUserId(8001L);
        history.setSalt("salt42");
        history.setPassword(HashUtils.sha256(plainPwd + "salt42" + 8001L));
        var f = fixture(true, false, List.of(history));
        invoke(f.monitor(), "checkPwdRisk", CHECK_PWD_RISK_TYPES, 8001L, "root", "超管甲", plainPwd, true);
        // 密码不在弱口令字典中，仅复用告警一条
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("历史密码重复"));
        assertEquals(TENANT_ADMIN_IDS, dto.getUserIds());
    }

    @Test
    void pwdReuseAlertMatchesBcryptHistory() throws Exception {
        // 历史行已为bcrypt格式（新种子或登录静默升级后）时，复用检测按bcrypt校验同样命中
        var plainPwd = "Str0ng!Pwd#8";
        var history = new SysPwdHistoryEntity();
        history.setUserId(8002L);
        history.setSalt(PasswordUtils.BCRYPT_SALT);
        history.setPassword(PasswordUtils.encode(plainPwd));
        var f = fixture(false, false, List.of(history));
        invoke(f.monitor(), "checkPwdRisk", CHECK_PWD_RISK_TYPES, 8002L, "zhangsan", "张三", plainPwd, false);
        // 密码不在弱口令字典中，仅复用告警一条
        assertEquals(1, f.sent().size());
        var dto = f.sent().getFirst();
        assertTrue(dto.getContent().contains("历史密码重复"));
        assertEquals(TENANT_ADMIN_IDS, dto.getUserIds());
    }

    /**
     * 装配被测实例：反射注入配置/缓存/通知/数据库桩
     *
     * @param superAdminHit  sys_admin 按账号查询的 any 结果（isSuperAdminAccount 用）
     * @param userAccountHit sys_user 按账号查询的 any 结果（isSuperAdminAccount 影子判定用）
     * @param pwdHistory     密码历史查询返回的实体列表（isPwdReused 用）
     * @return 被测实例与捕获的通知发送列表
     * @throws Exception 反射注入失败
     */
    private static Fixture fixture(boolean superAdminHit, boolean userAccountHit,
                                   List<SysPwdHistoryEntity> pwdHistory) throws Exception {
        var monitor = new LoginSecurityMonitor();
        setField(monitor, "configService", stubConfig());
        setField(monitor, "cacheService", stubCache());
        var sent = new ArrayList<SysNoticeDTO>();
        setField(monitor, "noticeService", stubNotice(sent));
        setField(monitor, "db", stubDb(superAdminHit, userAccountHit, pwdHistory));
        return new Fixture(monitor, sent);
    }

    /**
     * 配置服务桩：弱口令检测与锁定告警开关全开，自定义弱口令字典返回固定值
     *
     * @return 配置服务桩
     */
    private static IConfigService stubConfig() {
        return proxy(IConfigService.class, (_, method, args) -> switch (method.getName()) {
            case "getBoolean" -> true;
            case "getString" -> ConfigKey.WEAK_PWD_CUSTOM.equals(args[0]) ? WEAK_PWD : null;
            default -> defaultValue(method);
        });
    }

    /**
     * 缓存服务桩：告警去重恒未命中（getString 返回 null），store 为无操作
     *
     * @return 缓存服务桩
     */
    private static ICacheService stubCache() {
        return proxy(ICacheService.class, (_, method, _) -> switch (method.getName()) {
            case "getString", "store" -> null;
            default -> defaultValue(method);
        });
    }

    /**
     * 通知服务桩：捕获 sendNotice 传入的 DTO，其余方法无操作
     *
     * @param sent 捕获列表
     * @return 通知服务桩
     */
    private static INoticeService stubNotice(List<SysNoticeDTO> sent) {
        return proxy(INoticeService.class, (_, method, args) -> {
            if ("sendNotice".equals(method.getName())) {
                sent.add((SysNoticeDTO) args[0]);
                return null;
            }
            return defaultValue(method);
        });
    }

    /**
     * 数据库桩：queryable(实体类) 按实体分叉返回查询桩，where/select 链式返回自身，
     * toList/any 返回预设结果；不执行 lambda（测试无需真实 Proxy DSL）
     *
     * @param superAdminHit  sys_admin any 结果（toList 固定返回超管ID常量）
     * @param userAccountHit sys_user any 结果（toList 固定返回租户管理员ID常量）
     * @param pwdHistory     sys_pwd_history toList 结果
     * @return 数据库桩
     */
    private static EasyEntityQuery stubDb(boolean superAdminHit, boolean userAccountHit,
                                          List<SysPwdHistoryEntity> pwdHistory) {
        return proxy(EasyEntityQuery.class, (_, method, args) -> {
            if ("queryable".equals(method.getName()) && args != null && args.length == 1
                    && args[0] instanceof Class<?> entityClass) {
                if (entityClass == SysAdminEntity.class) {
                    return queryableStub(SUPER_ADMIN_IDS, superAdminHit);
                }
                if (entityClass == SysUserEntity.class) {
                    return queryableStub(TENANT_ADMIN_IDS, userAccountHit);
                }
                if (entityClass == SysPwdHistoryEntity.class) {
                    return queryableStub(pwdHistory, false);
                }
                return queryableStub(List.of(), false);
            }
            return defaultValue(method);
        });
    }

    /**
     * 单个实体查询桩：where/select 返回自身以支持链式调用，toList/any 返回预设结果
     *
     * @param toListResult toList 的返回列表
     * @param anyResult    any 的返回结果
     * @return 查询桩
     */
    private static EntityQueryable<?, ?> queryableStub(List<?> toListResult, boolean anyResult) {
        return (EntityQueryable<?, ?>) Proxy.newProxyInstance(
                LoginSecurityMonitorAudienceTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "select" -> p;
                    case "toList" -> toListResult;
                    case "any" -> anyResult;
                    default -> defaultValue(method);
                });
    }

    /**
     * 创建接口动态代理
     *
     * @param type    代理接口
     * @param handler 调用处理器
     * @param <T>     接口类型
     * @return 代理实例
     */
    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(LoginSecurityMonitorAudienceTest.class.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    /**
     * 未被桩覆盖方法的兜底返回值（基本类型给默认值，其余返回 null）
     *
     * @param method 被调用的方法
     * @return 兜底返回值
     */
    private static Object defaultValue(Method method) {
        var returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }

    /**
     * 反射注入私有 @Inject 字段
     *
     * @param target 目标实例
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 字段不存在或注入失败
     */
    private static void setField(Object target, String name, Object value) throws Exception {
        var field = LoginSecurityMonitor.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /**
     * 反射直调私有方法
     *
     * @param monitor    目标实例
     * @param methodName 方法名
     * @param paramTypes 参数类型
     * @param args       参数值
     * @throws Exception 方法不存在或调用失败
     */
    private static void invoke(LoginSecurityMonitor monitor, String methodName,
                               Class<?>[] paramTypes, Object... args) throws Exception {
        var method = LoginSecurityMonitor.class.getDeclaredMethod(methodName, paramTypes);
        method.setAccessible(true);
        method.invoke(monitor, args);
    }

    /**
     * 被测实例与捕获的通知发送列表
     *
     * @param monitor 被测实例
     * @param sent    捕获的通知DTO列表
     */
    private record Fixture(LoginSecurityMonitor monitor, List<SysNoticeDTO> sent) {
    }
}
