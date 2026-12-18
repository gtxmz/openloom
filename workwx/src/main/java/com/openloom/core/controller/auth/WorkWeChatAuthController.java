package com.openloom.core.controller.auth;

import cn.hutool.http.useragent.UserAgentUtil;
import com.openloom.common.constant.Constants;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.domain.security.LoginMethod;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.msg.IWorkWeChatSsoService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

@Controller
@Mapping("/auth")
@Valid
@XSlf4j
public class WorkWeChatAuthController {
    @Inject
    private IAuthService authService;
    @Inject
    private ICompanyService companyService;
    @Inject
    private IWorkWeChatSsoService workWeChatSsoService;

    /**
     * 企业微信单点登录：企业微信授权回调带上code参数，获取企微用户后完成登录并跳转
     *
     * @param ctx      web上下文
     * @param code     企业微信网页授权返回的code
     * @param redirect 登录成功后的跳转地址（为空时直接返回提示文本）
     * @param compId   公司/租户ID（为空时取默认公司/租户）
     * @param appName  企业微信应用名称（为空时取默认应用）
     */
    @Mapping("/workWxSso")
    @Get
    @AuthIgnore
    @RateLimit(scene = RateLimitScene.SSO, dims = {RateLimitDim.IP})
    public void workWxSso(Context ctx, String code, String redirect, Long compId, String appName) throws Throwable {
        if (StringUtils.isEmpty(redirect)) {
            ctx.render("跳转地址为空");
            return;
        }
        if (!isSafeRedirect(redirect)) {
            ctx.render("非法的重定向地址");
            return;
        }
        try {
            var comp = compId == null ? companyService.getDefaultCompany() : companyService.getById(compId);
            AssertUtils.notNull(comp, "公司/租户不存在");
            AuthSupport.setCompId(comp.getId());
            var ssoResult = workWeChatSsoService.getSsoUserInfo(code, appName);
            AssertUtils.notNull(ssoResult, "请求企业微信接口失败");
            if (ssoResult.getErrcode() == null || ssoResult.getErrcode() != 0) {
                var msg = ssoResult.getErrmsg();
                ctx.render(StringUtils.isNotEmpty(msg) ? msg : "企业微信接口返回错误码：" + ssoResult.getErrcode());
                return;
            }
            var ua = UserAgentUtil.parse(ctx.userAgent());
            var loginType = ua != null && ua.isMobile() ? LoginType.MOBILE : LoginType.PC;
            var ssoToken = authService.ssoLogin(comp.getId(), ssoResult.getUserId(), LoginMethod.WORK_WX_SSO, loginType);
            if (ssoToken == null) {
                // 账号开启登录令牌验证：待补验凭证 cookie 已下发，回跳登录页采集动态码
                ctx.redirect(Constants.LOGIN_URL);
                return;
            }
            ctx.redirect(redirect);
        } catch (Throwable e) {
            log.error("/auth/workWxSso error", e);
            //仅回显平台自身的业务异常文案，其余异常统一固定提示，避免把外部报文/框架信息反射给前端
            ctx.render(e instanceof BusinessException && StringUtils.isNotEmpty(e.getMessage())
                    ? e.getMessage() : "登录失败，请联系管理员");
        }
    }

    private static boolean isSafeRedirect(String redirect) {
        return redirect.startsWith("/") && !redirect.startsWith("//") && !redirect.contains("\\");
    }
}
