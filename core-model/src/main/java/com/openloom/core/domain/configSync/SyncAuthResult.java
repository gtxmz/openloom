package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 正式区同步入口的认证结果：短时同步令牌（仅用于随后的预检与执行请求）。
 */
@Data
public class SyncAuthResult {
    /**
     * 同步令牌（不透明随机串，随请求头传递）
     */
    private String token;
    /**
     * 有效期（秒）
     */
    private long expireSeconds;
    /**
     * 认证通过的超管账号
     */
    private String account;
}
