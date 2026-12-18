package com.openloom.core.service.auth;

import com.openloom.core.domain.security.TotpBindVO;
import com.openloom.core.domain.user.UserEntity;

/**
 * 登录令牌（TOTP）服务：令牌绑定/解绑、登录验证开关与动态码校验
 * <p>
 * 普通用户与超级管理员统一支持；动态码校验独立于登录流程，非登录场景
 * （如查询机密数据等敏感操作）可注入本服务复用校验能力
 */
public interface ITotpService {
    /**
     * 初始化登录令牌（TOTP）绑定：为当前登录账号生成密钥与二维码链接
     * <p>
     * 密钥先暂存缓存等待动态码确认，确认前不会写入数据库；重复调用会重新生成并刷新有效期
     *
     * @return 绑定信息（含otpauth链接与Base32密钥）
     */
    TotpBindVO bindInit();

    /**
     * 确认登录令牌（TOTP）绑定：校验动态码通过后写入密钥并默认开启登录验证，
     * 同时清除该账号遗留的登录失败计数与锁定
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    void bindConfirm(String totpCode);

    /**
     * 设置当前登录账号的登录验证开关（开启前必须已绑定令牌）
     *
     * @param enabled 登录时是否校验动态码
     */
    void setLoginEnabled(boolean enabled);

    /**
     * 解绑账号的登录令牌（清除密钥并关闭登录验证开关）
     *
     * @param userId  账号ID（普通用户或超管，雪花ID全局唯一）
     * @param isAdmin 是否为超级管理员账号（true对应sys_admin表，false对应sys_user表）
     */
    void deactivate(Long userId, boolean isAdmin);

    /**
     * 校验指定账号的动态码（供非登录场景复用；只要已绑定令牌即可校验，与登录验证开关无关）
     *
     * @param user     账号实体（普通用户或超管）
     * @param totpCode 待校验的动态码
     * @return 已绑定令牌且动态码有效返回true，未绑定或动态码错误返回false
     */
    boolean verify(UserEntity user, String totpCode);

    /**
     * 校验当前登录账号的动态码（通用验证接口；未绑定令牌或动态码错误时抛出异常）
     *
     * @param totpCode 待校验的动态码
     */
    void verifyCurrent(String totpCode);

    /**
     * 判断账号登录时是否需要校验动态码（已绑定令牌且登录验证开关未关闭；开关为空视为开启）
     *
     * @param user 账号实体
     * @return 需要动态码二次验证返回true
     */
    boolean isLoginRequired(UserEntity user);

    /**
     * 判断账号登录时是否需要校验动态码（按账号名路由普通用户与超管两张表）
     *
     * @param account 登录账号
     * @return 需要动态码二次验证返回true
     */
    boolean isLoginRequired(String account);
}
