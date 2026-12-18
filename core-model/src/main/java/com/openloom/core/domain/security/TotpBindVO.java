package com.openloom.core.domain.security;

import lombok.Data;

/**
 * 登录令牌（TOTP）绑定初始化结果（返回给前端渲染二维码）。
 * <p>
 * secret 仅本次返回，服务端同时将其暂存于缓存等待动态码确认，确认前不会落库。
 */
@Data
public class TotpBindVO {
    /**
     * 验证器扫码绑定的otpauth链接（otpauth://totp/...）
     */
    private String uri;
    /**
     * Base32编码的密钥（无法扫码时可手工录入验证器）
     */
    private String secret;
}
