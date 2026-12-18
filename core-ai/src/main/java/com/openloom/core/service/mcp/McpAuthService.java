package com.openloom.core.service.mcp;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpKeyDTO;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/**
 * MCP 端点鉴权：MCP 密钥（sys_mcp_key）→ 服务可用 → 归属账号可用 → IP 白名单 → 按归属账号建立登录身份。
 * <p>密钥与令牌管理完全解耦，不走令牌登录：身份由 {@link IAuthService#getUserInfo(Long)} 按归属账号构建
 * （含租户、角色、权限点），调用方必须在 finally 中 {@link AuthSupport#clear()}</p>
 */
@Component
@XSlf4j
public class McpAuthService {
    /**
     * 来源白名单配置键
     */
    private static final String ALLOWED_ORIGINS = ConfigKey.MCP_ALLOWED_ORIGINS;
    @Inject
    protected IMcpServerService serverService;
    @Inject
    protected IMcpKeyService keyService;
    @Inject
    protected IAuthService authService;
    @Inject
    protected IUserService userService;
    @Inject
    protected IConfigService configService;

    /**
     * 校验 MCP 密钥并建立登录身份。
     * <p>成功后当前线程持有登录态，调用方必须在 finally 中清理</p>
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     * @return 调用者信息
     */
    public McpCaller authenticate(String serverKey, Context ctx) {
        var key = extractKey(ctx);
        if (StringUtils.isEmpty(key)) {
            throw new McpException(McpErrors.UNAUTHORIZED, "缺少 API Key（X-Api-Key 或 Authorization: Bearer）");
        }
        var mcpKey = keyService.getByAccessKeyHash(HashUtils.sha256(key));
        if (mcpKey == null) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 无效");
        }
        assertKeyUsable(mcpKey, LocalDateTime.now());
        var server = serverService.getEnabledByKey(serverKey);
        if (server == null) {
            throw new McpException(McpErrors.SERVER_UNAVAILABLE, "MCP服务[" + serverKey + "]不存在或已停用");
        }
        var owner = mcpKey.getUserId() == null ? null : userService.getById(mcpKey.getUserId());
        assertOwner(owner, LocalDateTime.now());
        var ip = ContextUtils.getIp();
        assertIpAllowed(mcpKey.getAllowedIpList(), ip);
        try {
            var info = authService.getUserInfo(mcpKey.getUserId());
            AuthSupport.setUserInfo(info, false);
            //下游动态接口按 getLoginId() 判定登录态，补建本线程 token 身份（不写 token 缓存）
            AuthSupport.setLoginId(mcpKey.getUserId(), LoginType.API);
        } catch (BusinessException e) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 归属账号已失效");
        }
        return new McpCaller(mcpKey.getId(), mcpKey.getUserId(), ip, IdUtils.getUUID());
    }

    /**
     * 密钥自身状态校验：启用且未过期
     *
     * @param mcpKey 密钥
     * @param now    当前时间
     */
    static void assertKeyUsable(McpKeyDTO mcpKey, LocalDateTime now) {
        if (!Boolean.TRUE.equals(mcpKey.getEnable())) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 已禁用");
        }
        if (mcpKey.getOverdueTime() != null && !mcpKey.getOverdueTime().isAfter(now)) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 已过期");
        }
    }

    /**
     * 来源 IP 校验：白名单为空不限制
     *
     * @param allowedIpList 白名单
     * @param ip            调用来源 IP
     */
    static void assertIpAllowed(List<String> allowedIpList, String ip) {
        if (ListUtils.isEmpty(allowedIpList)) {
            return;
        }
        // 不可变集合的 contains(null) 会抛 NPE，取不到来源 IP 时直接按不在白名单处理
        if (ip == null || !allowedIpList.contains(ip)) {
            throw new McpException(McpErrors.FORBIDDEN, "当前IP不在密钥白名单内");
        }
    }

    /**
     * 归属账号校验：存在、启用且未过期
     *
     * @param owner 归属账号
     * @param now   当前时间
     */
    static void assertOwner(SysUserEntity owner, LocalDateTime now) {
        if (owner == null || !Boolean.TRUE.equals(owner.getEnable())) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 归属账号不存在或已停用");
        }
        if (owner.getOverdueTime() != null && !owner.getOverdueTime().isAfter(now)) {
            throw new McpException(McpErrors.UNAUTHORIZED, "API Key 归属账号已过期");
        }
    }

    /**
     * 浏览器来源校验：Origin 存在且配置了白名单时按清单匹配，不匹配拒绝 403；
     * 无 Origin（非浏览器客户端）不校验
     *
     * @param ctx 请求上下文
     */
    public void checkOrigin(Context ctx) {
        var origin = ctx.header("Origin");
        if (StringUtils.isEmpty(origin)) {
            return;
        }
        var allowed = allowedOrigins();
        if (allowed.isEmpty()) {
            return;
        }
        if (!allowed.contains(origin)) {
            throw new McpException(McpErrors.FORBIDDEN, "来源[" + origin + "]不允许访问 MCP 端点");
        }
    }

    /**
     * 允许的浏览器来源清单
     * <p>配置值来自 sys_config（无库值时回落 app.yml）</p>
     *
     * @return 来源清单（未配置为空）
     */
    private List<String> allowedOrigins() {
        var value = configService.getString(ALLOWED_ORIGINS);
        if (StringUtils.isEmpty(value)) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(StringUtils::isNotEmpty)
                .toList();
    }

    /**
     * 提取 API Key：X-Api-Key → Authorization: Bearer → X-Access-Token
     *
     * @param ctx 请求上下文
     * @return 明文密钥，未携带返回null
     */
    private String extractKey(Context ctx) {
        var apiKey = ctx.header("X-Api-Key");
        if (StringUtils.isNotEmpty(apiKey)) {
            return apiKey.trim();
        }
        var authorization = ctx.header("Authorization");
        if (StringUtils.isNotEmpty(authorization) && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            var value = authorization.substring(7).trim();
            if (StringUtils.isNotEmpty(value)) {
                return value;
            }
        }
        var accessToken = ctx.header("X-Access-Token");
        if (StringUtils.isNotEmpty(accessToken)) {
            return accessToken.trim();
        }
        return null;
    }
}