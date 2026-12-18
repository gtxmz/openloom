package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * 同步请求（测试区侧）：目标环境 + 正式区超管凭据 + 勾选的对象。
 * <p>
 * 凭据只在本次请求内存中使用，认证后立即丢弃，不落库、不写日志。
 */
@Data
public class SyncRemoteRequest {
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
     * 正式区超管密码
     */
    @NotBlank(message = "请输入正式区超管密码")
    private String password;
    /**
     * 登录令牌（TOTP）动态码
     */
    @NotBlank(message = "请输入登录令牌动态码")
    private String totpCode;
    /**
     * 勾选的入口对象
     */
    private List<SyncItemRef> entries = new ArrayList<>();
}
