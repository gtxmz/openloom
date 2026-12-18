package com.openloom.core.domain.auth;

import lombok.Data;

/**
 * adSSO 免密登录补验动态码的待验证凭证（缓存值）。
 * 域身份验证通过但账号已绑定登录令牌且开启登录验证时暂存，浏览器回跳登录页提交动态码后凭此凭证完成正式登录。
 */
@Data
public class AdssoTotpToken {
    /**
     * 公司/租户ID（验证阶段据此建立租户上下文）
     */
    private Long compId;
    /**
     * 域账号（平台登录账号）
     */
    private String userName;
    /**
     * 凭证签发时的客户端IP（校验阶段比对，不一致即销毁凭证）
     */
    private String clientIp;
    /**
     * 凭证签发时的浏览器UA摘要（MD5，校验阶段比对，不一致即销毁凭证）
     */
    private String uaHash;
}
