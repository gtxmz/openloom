package com.openloom.core.service.auth;

import com.openloom.core.domain.security.LoginMethod;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.domain.user.LockType;
import com.openloom.core.domain.user.LockedUser;
import com.openloom.core.domain.user.OnLineUser;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.UserEntity;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.core.handle.Context;

import java.io.IOException;
import java.util.List;

public interface IAuthService {
    /**
     * 账号密码登录接口
     *
     * @param username     登录名
     * @param password     密码
     * @param compId       公司id
     * @param type         登录类型
     * @param captchaToken 行为验证码一次性凭证（触发验证码闸门时必传，未触发时可为空）
     * @param totpCode     登录令牌（TOTP）动态码（超管已绑定令牌时必传，其余情况可为空）
     * @return token 登录成功返回token，失败则抛出异常
     */
    String login(String username, String password, Long compId, LoginType type, String captchaToken, String totpCode);

    /**
     * 执行登录
     *
     * @param method     登录方式
     * @param userEntity 用户信息
     * @param type       登录类型
     * @return 登录成功返回token，失败则抛出异常
     */
    String doLogin(LoginMethod method, UserEntity userEntity, LoginType type);

    /**
     * 域环境免密自动登录
     *
     * @param compId 公司/租户ID
     * @param key    用户信息的key
     * @return token
     */
    String adSsoLogin(@Nullable Long compId, @NonNull String key);

    /**
     * 通用单点登录
     *
     * @param compId     公司/租户ID
     * @param userName 用户名
     * @param method   登录方式
     * @param loginType 登录类型
     * @return token
     */
    String ssoLogin(Long compId, String userName, LoginMethod method, LoginType loginType);

    /**
     * 校验 adSSO 免密登录补验的动态码并完成登录（待验证凭证只从 HttpOnly cookie 读取，忽略请求参数）
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    void adSsoTotpVerify(String totpCode);

    /**
     * 模拟登录
     *
     * @param token  token
     * @param compId 公司/租户ID
     */
    void simulateLogin(String token, Long compId);

    /**
     * 获取当前在线用户列表
     *
     * @param query 查询参数
     * @return 在线用户列表
     */
    List<OnLineUser> getOnLineUserList(OnLineUser query);

    /**
     * 踢人下线：入参为在线列表下发的会话编号（token的SHA-256前16位十六进制），非该格式时按token原文兼容处理
     *
     * @param tokens 会话编号列表（兼容旧入参：token原文）
     */
    void kickOnLineUser(List<String> tokens);

    /**
     * 查询已被锁定的用户列表
     */
    List<LockedUser> getLockedUsers(LockedUser query);

    /**
     * 解锁用户（双轨锁定：按锁定类型分别解账号+IP级锁或账号级累计锁）
     *
     * @param account  账号
     * @param ip       ip（锁定类型为IP_ACCOUNT时必填，ACCOUNT时忽略）
     * @param lockType 锁定类型
     */
    void unLockUser(String account, String ip, LockType lockType);

    /**
     * 获取帆软报表单点登录的token
     *
     * @param userName 用户名
     * @return token
     */
    String getFrToken(String userName);

    /**
     * 获取模拟登录的url
     *
     * @param userId 用户ID
     * @return url
     */
    String getSimulateLoginUrl(Long userId);

    /**
     * 获取受限待办链接（供事件订阅方推送外部OA等平台使用，不暴露HTTP接口；
     * 链接长效可重复点击，每次点击免登换取短时效受限会话，仅可访问该待办的办理页）
     *
     * @param userId 办理人用户ID
     * @param taskId 待办任务ID
     * @return 相对路径链接（/auth/todoLogin?todoToken=..&redirect=..），由调用方拼接域名
     */
    String getTodoLoginUrl(Long userId, Long taskId);

    /**
     * 获取指定端的受限待办链接（PC 走业务表单页，移动走移动端流程表单页）
     *
     * @param userId 办理人用户ID
     * @param taskId 待办任务ID
     * @param mobile true=移动端链接，false=PC端链接
     * @return 相对路径链接（/auth/todoLogin?todoToken=..&redirect=..），由调用方拼接域名
     */
    String getTodoLoginUrl(Long userId, Long taskId, boolean mobile);

    /**
     * 受限待办免登：票据验签→按任务定租户→受限会话登录（绑定taskId）→组装用户信息快照→
     * 写token与受限标记cookie→校验后跳转办理页
     *
     * @param ctx       web上下文
     * @param todoToken 待办票据
     * @param redirect  跳转地址（须为/#/bizForm开头的站内hash路由，非法时回落登录页）
     */
    void todoLogin(Context ctx, String todoToken, String redirect);

    /**
     * 根据用户ID获取用于缓存的用户信息（含权限）
     *
     * @param userId 用户ID
     * @return 用户信息
     */
    UserInfo getUserInfo(Long userId);

    /**
     * 根据用户实体获取用于缓存的用户信息（含权限）
     *
     * @param userEntity 用户实体
     * @return 用户信息
     */
    UserInfo getUserInfo(UserEntity userEntity);

    /**
     * 解绑登录令牌（TOTP）：校验动态码通过后清除当前登录账号的令牌绑定
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    void unbindTotp(String totpCode);

    /**
     * 校验超管凭据（配置同步接收端专用）：账号 + 密码 + 动态码，且不创建登录会话。
     * <p>
     * 与登录接口的区别：动态码为强制项，不依赖「登录令牌校验」开关——账号未绑定登录令牌时直接拒绝；
     * 校验失败的计数与账号锁定复用登录的失败处理。
     *
     * @param account  超管账号
     * @param password 密码明文
     * @param totpCode 登录令牌（TOTP）动态码
     * @return 校验通过的超级管理员实体
     */
    SysAdminEntity verifySuperAdminCredentials(String account, String password, String totpCode);

    /**
     * 校验当前登录超管的动态码（危险操作二次确认专用：初始化清零等不可回退动作）。
     * <p>
     * 与 {@link #verifySuperAdminCredentials} 同口径：动态码为强制项，当前账号未绑定登录令牌时直接拒绝；
     * 校验失败计入登录失败计数与账号锁定。
     *
     * @param totpCode 登录令牌（TOTP）动态码
     * @return 校验通过的超级管理员实体
     */
    SysAdminEntity verifyCurrentAdminTotp(String totpCode);
}
