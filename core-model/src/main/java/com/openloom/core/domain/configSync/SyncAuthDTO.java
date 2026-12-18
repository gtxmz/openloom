package com.openloom.core.domain.configSync;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 正式区同步入口的凭据认证入参：超管账号 + 密码 + 动态码。
 * <p>
 * 该接口只做凭据校验并签发短时同步令牌，不创建登录会话；动态码为强制项，
 * 账号未绑定登录令牌（TOTP）时直接拒绝。
 */
@Data
public class SyncAuthDTO {
    /**
     * 超管账号
     */
    @NotBlank(message = "账号不能为空")
    private String account;
    /**
     * 密码
     */
    @NotBlank(message = "密码不能为空")
    private String password;
    /**
     * 登录令牌（TOTP）动态码
     */
    @NotBlank(message = "动态码不能为空")
    private String totpCode;
}
