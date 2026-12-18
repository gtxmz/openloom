package com.openloom.core.utils;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.http.useragent.UserAgent;
import cn.hutool.http.useragent.UserAgentUtil;
import com.openloom.common.exception.NotWebContextException;
import com.openloom.core.constant.Cookies;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.core.handle.Context;



/**
 * 请求上下文工具
 */
@XSlf4j
public class ContextUtils {
    //异步任务没有请求上下文环境，可以在执行异步任务时设置，执行完成后要清空
    private static final ThreadLocal<Context> context = new ThreadLocal<>();

    public static void setContext(Context c) {
        context.set(c);
    }

    public static void clearContext() {
        context.remove();
    }

    /**
     * 从请求中读取指定名称参数的值
     *
     * @param paramName 参数名
     * @return 参数值
     */
    @Nullable
    public static String getParamFromRequest(@NonNull String paramName) {
        var request = getContextNotNull();
        // 1. 尝试从请求体里面读取
        var paramValue = request.param(paramName);
        // 2. 尝试从header里读取
        if (ObjectUtil.isEmpty(paramValue)) {
            paramValue = request.header(paramName);
        }
        // 3. 尝试从cookie里读取
        if (ObjectUtil.isEmpty(paramValue)) {
            paramValue = request.cookie(paramName);
        }
        return paramValue;
    }

    @Nullable
    public static Context getContext() {
        return Context.current() == null ? context.get() : Context.current();
    }

    /**
     * 获取请求上下文
     *
     * @return 请求上下文
     */
    @NonNull
    public static Context getContextNotNull() {
        Context current = Context.current() == null ? context.get() : Context.current();
        if (current == null) {
            log.error("==> 非Web上下文无法获取Request");
            throw new NotWebContextException();
        } else {
            return current;
        }
    }

    /**
     * 获取当前请求者的IP
     *
     * @return ip
     */
    @Nullable
    public static String getIp() {
        try {
            var current = Context.current() == null ? context.get() : Context.current();
            if (current == null) {
                return null;
            }
            return IpUtils.getIp(current);
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 获取当前请求的浏览器标识
     *
     * @return 浏览器标识，例：Chrome|135.0.0.0|Windows|pc
     */
    @Nullable
    public static String getBrowser() {
        try {
            UserAgent ua = UserAgentUtil.parse(getContextNotNull().userAgent());
            return String.format("%1$s|%2$s|%3$s|%4$s", ua.getBrowser(), ua.getVersion(),
                    ua.getPlatform(), (ua.isMobile() ? "mobile" : "pc"));
        } catch (Throwable e) {
            log.error("==> 获取浏览器信息失败", e);
            return null;
        }
    }

    /**
     * 获取当前web请求上下文的Action方法名称（包含参数及参数的注解）
     * 例：com.openloom.api.controller.UserController.updateStatus(@NotNull Long id, @NotNull Boolean enable)
     */
    @Nullable
    public static String getActionName() {
        return getActionName(getContextNotNull());
    }

    /**
     * 获取指定web请求上下文的的Action方法名称（包含参数及参数的注解）
     * 例：com.openloom.api.controller.UserController.updateStatus(@NotNull Long id, @NotNull Boolean enable)
     *
     * @param ctx web请求上下文
     */
    @Nullable
    public static String getActionName(@Nullable Context ctx) {
        if (ctx == null) {
            return null;
        }
        // 响应本次请求的action方法
        var action = ctx.action();
        if (action != null) {// 有可能404，没有action
            var builder = new StringBuilder();
            builder.append(action.controller().clz().getName()).append(".").append(action.method().getName()).append("(");
            var paramWraps = action.method().getParamWraps();
            for (var i = 0; i < paramWraps.length; i++) {
                // 当前参数的包装器
                var paramWrap = paramWraps[i];
                // 当前参数的注解
                var annoS = paramWrap.getAnnoS();
                for (var anno : annoS) {
                    builder.append("@").append(anno.annotationType().getSimpleName()).append(" ");
                }
                // 当前参数的类型
                builder.append(paramWrap.getTypeEggg().getType().getSimpleName()).append(" ");
                // 当前参数的名称
                builder.append(paramWrap.getName());
                if (i < paramWraps.length - 1) {// 最后一个参数后面不加逗号
                    builder.append(", ");
                }
            }
            builder.append(")");
            return builder.toString();
        }
        return null;
    }

    /**
     * 是否web请求环境下
     *
     * @return 是否web请求环境
     */
    public static boolean isWebRequest() {
        return Context.current() != null;
    }


    /**
     * 下发token会话cookie（带HttpOnly与SameSite=Strict）及配套的登录态标记cookie。
     * 注意Set-Cookie是整条覆盖的：不带SameSite的重新下发会让该属性退回浏览器默认值（Lax），
     * 因此token会话cookie的所有下发点必须统一走本方法。
     * path必须显式设为/（对齐Solon cookieSet的默认值）：缺省Path段时浏览器按RFC6265
     * default-path规则把cookie挂到接口所在目录（如/api/auth），前端页面document.cookie将读不到
     * token cookie带HttpOnly后前端JS读不到token，登录态信号改读同方法下发的标记cookie
     * （值恒为"1"，不含敏感信息，生命周期与token一致，单一代码路径保证发token必发标记）
     *
     * @param ctx    请求上下文
     * @param name   cookie名称
     * @param value  cookie值
     * @param maxAge 有效期（秒），小于0表示会话cookie（与Solon cookieSet语义一致）
     */
    public static void setCookieStrict(@NonNull Context ctx, String name, String value, int maxAge) {
        var cookie = new Cookie(name, value);
        if (maxAge >= 0) {
            cookie.setMaxAge(maxAge);
        }
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setAttribute("SameSite", "Strict");
        ((HttpServletResponse) ctx.response()).addCookie(cookie);
        // 同步下发登录态标记cookie：token为HttpOnly后前端JS读不到token，登录态判断改读本标记
        var loginFlag = new Cookie(Cookies.LOGIN_FLAG, "1");
        if (maxAge >= 0) {
            loginFlag.setMaxAge(maxAge);
        }
        loginFlag.setPath("/");
        loginFlag.setAttribute("SameSite", "Strict");
        ((HttpServletResponse) ctx.response()).addCookie(loginFlag);
    }
}
