package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 候选清单差异查询：目标环境 + 正式区超管凭据（每次打开候选清单都重新认证）。
 * <p>
 * 凭据只在本次请求内存中使用，认证后立即丢弃，不落库、不写日志。
 */
@Data
public class SyncCandidateDiffQuery {
    /**
     * 目标环境 ID（sys_config_sync_source 主键）
     */
    @NotNull(message = "请选择目标环境")
    private Long sourceId;
    /**
     * 正式区超管账号
     */
    @NotBlank(message = "请输入正式区超管账号")
    private String account;
    /**
     * 正式区超管密码（浏览器端 RSA 加密后的密文）
     */
    @NotBlank(message = "请输入正式区超管密码")
    private String password;
    /**
     * 登录令牌（TOTP）动态码
     */
    @NotBlank(message = "请输入登录令牌动态码")
    private String totpCode;
}
