package com.openloom.core.controller.auth;

import cn.hutool.core.net.URLEncodeUtil;
import cn.hutool.http.useragent.UserAgent;
import cn.hutool.http.useragent.UserAgentUtil;
import cloud.tianai.captcha.validator.common.model.dto.ImageCaptchaTrack;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.auth.Admin;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.IpLimit;
import com.openloom.core.constant.Cookies;
import com.openloom.core.constant.Perms;
import com.openloom.common.constant.ValidMsg;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.security.LoginMethod;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.domain.security.SystemTitleVO;
import com.openloom.core.domain.user.LockType;
import com.openloom.core.domain.user.LockedUser;
import com.openloom.core.domain.user.OnLineUser;
import com.openloom.core.service.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.service.impl.http.HttpSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.auth.ITotpService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.security.ICaptchaService;
import com.openloom.core.service.user.IUserService;

@Controller
@Mapping("/auth")
@Valid
@XSlf4j
public class AuthController {
    @Inject
    private IAuthService authService;
    @Inject
    private ITotpService totpService;
    @Inject
    private ICompanyService companyService;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IConfigService configService;
    @Inject
    private IUserService userService;
    @Inject
    private ICaptchaService captchaService;
    @Inject("${" + ConfigKey.TOKEN_NAME + "}")
    private String tokenName;

    /**
     * 获取服务器时间
     *
     * @return 时间（yyyyMMddHHmmss格式字符串)
     */
    @Mapping("/getTime")
    @AuthIgnore
    @Post
    public ApiResult getTime() {
        return ApiResult.ok(null, DateUtils.nowString(DateUtils.YYYYMMDDHHMMSS));
    }

    /**
     * 获取系统标题信息（系统名称、公司/租户名称与是否启用免密登录）
     *
     * @param compId 公司/租户ID（未登录时由登录页传入当前选中的租户，为空则按登录用户所属租户或默认租户解析）
     * @return 系统标题信息（未开启显示租户名称或未解析到时租户名称为空）
     */
    @Mapping("/getTitle")
    @AuthIgnore
    @Post
    public ApiResult getTitle(Long compId) {
        var result = new SystemTitleVO();
        result.setTitle(configService.getString(ConfigKey.TITLE));
        if (Boolean.TRUE.equals(configService.getBoolean(ConfigKey.TITLE_SHOW_COMPANY_NAME))) {
            result.setCompanyName(resolveCompanyName(compId));
        }
        result.setAdSsoEnabled(resolveAdSsoEnabled(compId));
        return ApiResult.ok(result);
    }

    /**
     * 解析当前租户是否启用免密登录：租户解析与 /auth/adsso 一致（指定租户优先，其次默认带域租户），
     * 且免密登录地址与用户查询接口均已配置时才启用，登录页据此决定是否展示免密登录按钮
     *
     * @param compId 指定的公司/租户ID
     * @return 是否启用免密登录
     */
    private boolean resolveAdSsoEnabled(Long compId) {
        SysCompEntity comp = compId == null ? null : companyService.getById(compId);
        if (comp == null) {
            comp = companyService.getDefaultCompWithDomain();
        }
        return comp != null && StringUtils.isNotEmpty(comp.getAdssoUrl()) && StringUtils.isNotEmpty(comp.getAdssoUserInfoCode());
    }

    /**
     * 解析要展示的公司/租户名称：指定租户优先，其次当前登录用户所属租户，最后回落到默认租户
     *
     * @param compId 指定的公司/租户ID
     * @return 公司/租户名称，未解析到时为null
     */
    private String resolveCompanyName(Long compId) {
        SysCompEntity comp = compId == null ? null : companyService.getById(compId);
        if (comp == null) {
            var userInfo = AuthSupport.getUserInfo();
            if (userInfo != null && userInfo.getCompId() != null) {
                comp = companyService.getById(userInfo.getCompId());
            }
        }
        if (comp == null) {
            comp = companyService.getDefaultCompany();
        }
        return comp == null ? null : comp.getName();
    }

    @Mapping("/getRandomKey")
    @AuthIgnore
    @Post
    @RateLimit(scene = RateLimitScene.RANDOM_KEY)
    public ApiResult getRandomKey() {
        var randomKey = StringUtils.randomString(14);
        cacheService.store(Constants.RANDOM_KEY_PRE_SYMBOLS + randomKey, randomKey, 60);
        return ApiResult.ok(null, randomKey);
    }

    /**
     * 登录页面加载后会自动请求本接口检查浏览器版本是否兼容
     */
    @Mapping("/checkBrowser")
    @AuthIgnore
    @Post
    public ApiResult checkBrowser() {
        // 获取请求头中的浏览器信息
        // 例：Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36 Edg/125.0.0.0
        String userAgent = Context.current().userAgent();
        if (StringUtils.isEmpty(userAgent)) {
            return ApiResult.ok("未获取到浏览器类型");
        }
        // 解析浏览器信息字符串
        UserAgent ua = UserAgentUtil.parse(userAgent);
        // 获取解析后的浏览器版本字符串，例：125.0.0.0
        String versionStr = ua.getVersion();
        Integer version = null;
        if (StringUtils.isNotEmpty(versionStr)) {
            // 版本号中有小数点则取第一个小数点前面的数字
            if (versionStr.contains(".")) {
                versionStr = versionStr.substring(0, versionStr.indexOf("."));
            }
            // 版本号字符串转整型
            try {
                version = Integer.parseInt(versionStr);
            } catch (Throwable ignore) {
            }
        }
        ApiResult result;
        String updateMsg = "浏览器版本过低，使用本系统可能会有兼容性问题，请升级浏览器！";
        if (version == null) {
            result = ApiResult.ok("未获取到浏览器版本号，无法检查兼容性");
        } else {
            switch (ua.getBrowser().toString()) {
                case "MSEdge":
                case "Firefox":
                case "Chrome":
                    // Edge、Chrome、FireFox版本号小于90就提示不兼容
                    if (version < 90) {
                        result = ApiResult.error(updateMsg);
                    } else {
                        result = ApiResult.ok();
                    }
                    break;
                case "Safari":
                    // Safari版本号小于15提示不兼容
                    if (version < 15) {
                        result = ApiResult.error(updateMsg);
                    } else {
                        result = ApiResult.ok();
                    }
                    break;
                default:
                    if (ua.isMobile()) {
                        result = ApiResult.ok("移动端访问，一般情况下都是兼容的");
                    } else {
                        if (ua.getBrowser().toString().equals("wxwork")) {
                            result = ApiResult.ok("微信企业版浏览器支持访问");
                        } else {
                            result = ApiResult.error("未知的浏览器类型：" + ua.getBrowser().toString() + "，版本：" + ua.getVersion());
                        }
                    }
                    break;
            }
        }
        return result;
    }

    @Mapping("/heartbeat")
    @Post
    public Object heartbeat() {
        //心跳接口，具体操作由全局路由拦截器执行，接口不需要有任何操作
        //如果有需要额外进行的操作，可以在此添加代码
        return null;
    }

    /**
     * 用户登录（PC端）
     *
     * @param account  账号（用前端公钥加密过的）
     * @param password 密码+14位随机字符串（用前端公钥加密过的）
     * @param totpCode 登录令牌（TOTP）动态码（超管已绑定令牌时必传，未绑定或非超管可为空）
     * @return 认证结果（token已通过HttpOnly cookie下发，不在响应体中返回）
     */
    @Mapping("/login")
    @AuthIgnore
    @IpLimit(ConfigKey.IP_LIMIT_LOGIN)
    @Post
    @RateLimit(scene = RateLimitScene.LOGIN)
    @SuppressWarnings("deprecation")
    public ApiResult doLogin(String account, String password, Long compId, Boolean mobile, String captchaToken, String totpCode) {
        var rawAccount = "";
        var rawPwd = "";
        try {
            rawAccount = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(account) : RsaUtils.decryptByPrivateKey(account);
            rawPwd = RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(password) : RsaUtils.decryptByPrivateKey(password);
        } catch (Throwable e) {
            log.error("解密前端传递的账号或密码失败！", e);
        }
        // 前端传递的密码解密后14位是随机字符串，取后14位验证该随机字符串是否有效
        // 该随机串应是在getRandomKey接口获取的（60秒有效期，用完就失效）
        if (rawPwd.length() > 14) {
            var randomStr = rawPwd.substring(rawPwd.length() - 14);
            var randomStrKey = Constants.RANDOM_KEY_PRE_SYMBOLS + randomStr;
            // 取值即删，避免check-then-act非原子导致的并发重放
            var cacheRandomStr = cacheService.getAndRemove(randomStrKey);
            AssertUtils.isTrue(randomStr.equals(cacheRandomStr), ValidMsg.USER_PWD_ERR);
            rawPwd = rawPwd.substring(0, rawPwd.length() - 14);
        } else {// 密码必须大于14位
            throw new ArgumentException(ValidMsg.USER_PWD_ERR);
        }
        if (StringUtils.isEmpty(rawAccount)) {
            rawAccount = account;
        }
        authService.login(rawAccount, rawPwd, compId, (mobile == null || !mobile) ? LoginType.PC : LoginType.MOBILE, captchaToken, totpCode);
        return ApiResult.ok();
    }

    /**
     * 生成行为验证码（滑块）
     *
     * @return 验证码图片数据（含id，不含答案坐标）
     */
    @Mapping("/captcha/gen")
    @AuthIgnore
    @Post
    @RateLimit(scene = RateLimitScene.CAPTCHA_GEN)
    public ApiResult captchaGen() {
        return ApiResult.ok(captchaService.generate());
    }

    /**
     * 校验行为验证码滑块轨迹，通过后发放一次性凭证
     *
     * @param id    验证码id
     * @param track 滑动轨迹
     * @return 一次性凭证token
     */
    @Mapping("/captcha/check")
    @AuthIgnore
    @Post
    @RateLimit(scene = RateLimitScene.CAPTCHA_CHECK)
    public ApiResult captchaCheck(@NotBlank(message = "验证码id不能为空") String id,
                                  @NotNull(message = "验证码轨迹不能为空") ImageCaptchaTrack track) {
        return ApiResult.ok(null, captchaService.check(id, track));
    }

    /**
     * 初始化登录令牌（TOTP）绑定：为当前登录账号生成二维码链接与密钥
     *
     * @return 绑定信息（含otpauth链接与Base32密钥）
     */
    @Mapping("/totp/bindInit")
    @Post
    @Log(businessType = BusinessType.OTHER, module = "登录令牌")
    public ApiResult totpBindInit() {
        return ApiResult.ok(totpService.bindInit());
    }

    /**
     * 确认登录令牌（TOTP）绑定：校验动态码通过后完成绑定并默认开启登录验证
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Mapping("/totp/bindConfirm")
    @Post
    @Log(businessType = BusinessType.UPDATE, module = "登录令牌")
    public void totpBindConfirm(@NotBlank(message = "动态码不能为空") String totpCode) {
        totpService.bindConfirm(totpCode);
    }

    /**
     * 解绑登录令牌（TOTP）：校验动态码通过后解绑
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Mapping("/totp/unbind")
    @Post
    @RateLimit(scene = RateLimitScene.TOTP_UNBIND)
    @Log(businessType = BusinessType.UPDATE, module = "登录令牌")
    public void totpUnbind(@NotBlank(message = "动态码不能为空") String totpCode) {
        authService.unbindTotp(totpCode);
    }

    /**
     * 设置当前登录账号的登录验证开关：开启后登录需校验动态码（开启前必须已绑定令牌）
     *
     * @param enabled 登录时是否校验动态码
     */
    @Mapping("/totp/loginSwitch")
    @Post
    @Log(businessType = BusinessType.UPDATE, module = "登录令牌")
    public void totpLoginSwitch(@NotNull(message = "登录验证开关不能为空") Boolean enabled) {
        totpService.setLoginEnabled(enabled);
    }

    /**
     * 校验当前登录账号的动态码（通用验证接口，供敏感操作二次验证使用）
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Mapping("/totp/verify")
    @Post
    @RateLimit(scene = RateLimitScene.TOTP_VERIFY)
    @Log(businessType = BusinessType.OTHER, module = "登录令牌")
    public void totpVerify(@NotBlank(message = "动态码不能为空") String totpCode) {
        totpService.verifyCurrent(totpCode);
    }

    /**
     * 退出当前登录的账号
     */
    @Mapping("/signOut")
    @AuthIgnore
    @Post
    public void signOut() {
        var userInfo = AuthSupport.getUserInfo();
        if (userInfo != null) {
            Context.current().cookieRemove(tokenName);
            Context.current().cookieRemove(Cookies.LOGIN_FLAG);
            AuthSupport.logout();
            // 登出后设置下本地线程变量中的userInfo，便于日志记录时能记录到用户，在全局过滤器最后会清除该变量
            AuthSupport.setUserInfo(userInfo, false);
        }
    }

    /**
     * AD域免密自动登录接口
     *
     * @param ctx web上下文
     */
    @Mapping("/adsso")
    @AuthIgnore
    @IpLimit(ConfigKey.IP_LIMIT_LOGIN)
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void adSso(Context ctx, Long compId, String compCode, String key) {
        try {
            SysCompEntity comp = null;
            if (compId != null) {
                comp = companyService.getById(compId);
            } else {
                if (StringUtils.isNotEmpty(compCode)) {
                    comp = companyService.getByCode(compCode);
                }
            }
            if (comp == null) {
                comp = companyService.getDefaultCompWithDomain();
            }
            AssertUtils.notNull(comp, "公司/租户不存在");
            String token;
            AssertUtils.notEmpty(comp.getAdssoUrl(), "公司/租户未配置ADSSO地址");
            if (StringUtils.isNotEmpty(key)) {
                // 使用adsso进行免密登录
                token = authService.adSsoLogin(comp.getId(), key);
            } else {
                ctx.redirect(comp.getAdssoUrl());
                return;
            }
            if (StringUtils.isNotEmpty(token)) {
                // adssoToken仅作"已获取会话"的触发标记（常数不含敏感信息），真实token已由登录服务下发为HttpOnly cookie
                ctx.cookieSet("adssoToken", "1");
            }
            ctx.redirect(Constants.LOGIN_URL);
        } catch (Throwable e) {
            String cookieMsg;
            if (e instanceof BusinessException) {
                // 业务异常才透出具体原因，其他异常（数据库/NPE等）不向客户端暴露内部明细
                cookieMsg = e.getMessage();
                log.error("/auth/adsso error\n{}", e.getMessage());
            } else {
                cookieMsg = "登录失败，请联系管理员";
                log.error("/auth/adsso error", e);
            }
            if (StringUtils.isNotEmpty(cookieMsg)) {
                ctx.cookieSet(Cookies.MSG_KEY, URLEncodeUtil.encode(cookieMsg));
                ctx.cookieSet(Cookies.MSG_TYPE, "error");
            }
            ctx.redirect(Constants.LOGIN_URL);
        }
    }

    /**
     * 校验 adSSO 免密登录补验的动态码并完成登录（待验证凭证只从 HttpOnly cookie 读取，忽略请求参数中的凭证）
     *
     * @param totpCode 验证器上显示的6位动态码
     */
    @Mapping("/adssoTotpVerify")
    @AuthIgnore
    @IpLimit(ConfigKey.IP_LIMIT_LOGIN)
    @Post
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void adSsoTotpVerify(@NotBlank(message = "动态码不能为空") String totpCode) {
        authService.adSsoTotpVerify(totpCode);
    }

    /**
     * 将报表url根据当前用户信息转换为报表单点登录的url
     *
     * @param url 报表url
     * @return 报表单点登录的url
     */
    @Mapping("/reportSsoUrl")
    @Post
    public String reportSsoUrl(String url) {
        if (StringUtils.isEmpty(url)) {
            return null;
        }
        var userInfo = AuthSupport.getUserInfo();
        if (userInfo != null) {
            var token = authService.getFrToken(userInfo.getUserName());
            if (StringUtils.isNotEmpty(token)) {
                if (!url.contains("?")) {
                    url += "?";
                } else {
                    if (!url.endsWith("&"))
                        url += "&";
                }
                url += "ssoToken=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
            }
        }
        return url;
    }

    @Mapping("/getSimulateLoginUrl")
    @Admin
    @Post
    @Log(businessType = BusinessType.SELECT, module = "认证管理-模拟登录地址")
    public String getSimulateLoginUrl(Long userId) {
        return authService.getSimulateLoginUrl(userId);
    }

    @Mapping("/simulateLogin")
    @Get
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void simulateLogin(String simulateToken, Long compId) {
        if (StringUtils.isNotEmpty(simulateToken)) {
            authService.simulateLogin(simulateToken, compId);
        }
    }

    /**
     * 受限待办免登（外部OA待办链接入口）：票据验签后换取受限会话并跳转待办办理页。
     * 不加@IpLimit（OA用户IP千差万别），重定向合法性在服务内校验
     *
     * @param ctx       web上下文
     * @param todoToken 待办票据
     * @param redirect  跳转地址（仅放行/#/bizForm开头的站内hash路由）
     */
    @Mapping("/todoLogin")
    @Get
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void todoLogin(Context ctx, String todoToken, String redirect) {
        authService.todoLogin(ctx, todoToken, redirect);
    }

    /**
     * 本接口用于将页面集成到帆软报表平台中
     * 使得本项目的动态页面功能可以在帆软报表平台中使用
     * 需要在参数配置中有关于open-loom.fine-report.user-info-key的配置
     * 该接口由帆软报表平台的FrSSO插件提供
     * 原理：
     * 在帆软报表平台的Nginx配置中将本系统也配置进去，使得可以同源访问
     * 此时帆软中访问本接口时浏览器会自动带上帆软的cookie
     * 本接口使用cookie中的token去请求上述接口得到用户信息，然后进行单点登录
     */
    @Mapping("/frLogin")
    @Get
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void frLogin(Context ctx) throws Throwable {
        var token = ctx.cookie("fine_auth_token");
        if (StringUtils.isEmpty(token)) {
            ctx.render("未获取到token");
            return;
        }
        var frApiUrl = configService.getString(ConfigKey.FINE_REPORT_USER_INFO_KEY);
        if (StringUtils.isEmpty(frApiUrl)) {
            ctx.render("未配置FineReport用户信息接口地址");
            return;
        }
        var result = HttpSupport.get(frApiUrl)
                .header("Cookie", "fine_auth_token=" + token)
                .client(b -> b.readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS))
                .executeResult();
        if (result.successful()) {
            var body = result.bodyText();
            var userName = JsonUtils.selectObj(body, "$.userName", String.class);
            if (StringUtils.isNotEmpty(userName)) {
                var userInfo = userService.getByAccount(userName);
                if (userInfo != null) {
                    var comp = companyService.getDefaultCompany();
                    if (comp == null) {
                        ctx.render("未配置默认公司/租户");
                        return;
                    }
                    var redirect = ctx.param("redirect");
                    if (StringUtils.isEmpty(redirect)) {
                        ctx.render("未配置重定向地址");
                        return;
                    }
                    if (!isSafeRedirect(redirect)) {
                        ctx.render("非法的重定向地址");
                        return;
                    }
                    var access_token = authService.ssoLogin(comp.getId(), userName, LoginMethod.SSO, LoginType.PC);
                    if (access_token == null) {
                        // 账号开启登录令牌验证：待补验凭证 cookie 已下发，回跳登录页采集动态码
                        ctx.redirect(Constants.LOGIN_URL);
                        return;
                    }
                    ContextUtils.setCookieStrict(ctx, tokenName, access_token, -1);
                    ctx.redirect(redirect);
                } else {
                    ctx.render("用户名[" + userName + "]不存在");
                }
            } else {
                ctx.render("解析用户信息失败");
            }
        } else {
            ctx.render("请求获取用户信息失败");
        }
    }

    /**
     * 判定回跳地址是否为站内相对路径：仅允许以单个 / 开头（拒绝 //host 协议相对地址与反斜杠变体）
     *
     * @param redirect 回跳地址
     * @return 合法返回true
     */
    private static boolean isSafeRedirect(String redirect) {
        return redirect.startsWith("/") && !redirect.startsWith("//") && !redirect.contains("\\");
    }

    @Mapping("/onlineList")
    @AuthPerm(Perms.USER_ONLINE_LIST)
    @Post
    public ApiResult onlineList(OnLineUser query) {
        return ApiResult.ok(authService.getOnLineUserList(query));
    }

    @Mapping("/onlineKick")
    @AuthPerm(Perms.USER_ONLINE_KICK)
    @Log(module = "认证管理", businessType = BusinessType.DELETE)
    @Post
    public ApiResult onlineKick(@NotNull(message = "token不能为空") List<String> tokens) {
        authService.kickOnLineUser(tokens);
        return ApiResult.ok();
    }

    @Mapping("/lockedUserList")
    @AuthPerm(Perms.USER_LOCKED_LIST)
    @Post
    public ApiResult lockedUserList(LockedUser query) {
        return ApiResult.ok(authService.getLockedUsers(query));
    }

    @Mapping("/unLockUser")
    @AuthPerm(Perms.USER_UNLOCK)
    @Log(module = "认证管理", businessType = BusinessType.OTHER)
    @Post
    public void unLockUser(@NotBlank(message = "账号不能为空") String account, String ip,
                           @NotNull(message = "锁定类型不能为空") LockType lockType) {
        authService.unLockUser(account, ip, lockType);
    }

    @Mapping("/getAllowMobilePwdLogin")
    @AuthIgnore
    @Get
    public boolean getAllowMobileLogin() {
        var allow = configService.getBoolean(ConfigKey.ALLOW_MOBILE_PWD_LOGIN);
        return allow == null || allow;
    }
}
