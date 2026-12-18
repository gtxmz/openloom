package com.openloom.core.domain.security;

import lombok.Getter;

/**
 * 接口限流场景枚举（注册制：新增限流场景在此登记默认桶参数，禁止在业务代码中散落裸限流参数）
 * <p>
 * 限流采用令牌桶模型：每个「场景 × 维度」各有一个虚拟的桶，里面装着令牌。
 * 请求到达时先从桶里取走 1 枚——取到就放行，取不到（桶空）就拒绝（HTTP 429）。桶会随时间自动回填令牌：
 * <ul>
 * <li>桶容量：桶最多能攒下的令牌数，代表「瞬时突发允许量」——桶满时最多能连续通过这么多次请求，初始桶是满的；</li>
 * <li>每秒补充速率：桶每秒回填的令牌数，代表「长期平均放行速度」——如 0.05 表示每 20 秒回填 1 枚（长期平均 3 次/分钟）。</li>
 * </ul>
 * 量化举例：桶容量 5、速率 0.05 个/秒时，瞬间连打 10 个请求，前 5 个通过、后 5 个被拒；
 * 被拒的请求约 20 秒后才又能通过 1 个。即「允许偶尔突发，但不允许持续高频」。
 * <p>
 * 每个场景的三个维度（IP/设备/账号）各有默认桶参数，可被系统配置覆盖，配置key形如
 * open-loom.ratelimit.{keyName}.{dim infix}-capacity / -rate（前缀见ConfigKey.RATE_LIMIT_PRE）。
 * 某维度容量或速率小于等于 0，表示该维度不限流。
 */
@Getter
public enum RateLimitScene {
    /**
     * 账号密码登录接口
     */
    LOGIN("login", 20, 1, 20, 1, 10, 1),
    /**
     * MCP 协议端点（鉴权前按 IP 限流，防密钥爆破与端点滥用；AI 客户端正常调用多为突发批量请求）
     */
    MCP_CALL("mcp-call", 120, 5, 0, 0, 0, 0),
    /**
     * 登录随机串接口
     */
    RANDOM_KEY("random-key", 20, 1, 20, 1, 0, 0),
    /**
     * 行为验证码生成接口
     */
    CAPTCHA_GEN("captcha-gen", 20, 1, 10, 1, 0, 0),
    /**
     * 行为验证码校验接口
     */
    CAPTCHA_CHECK("captcha-check", 20, 1, 10, 1, 0, 0),
    /**
     * 旁路登录入口（adsso/frLogin/simulateLogin/todoLogin），仅IP维度宽松限流
     */
    SSO("sso", 20, 1, 0, 0, 0, 0),
    /**
     * 校验当前登录账号动态码（TOTP）接口：敏感操作二次验证入口，账号维度从严，防6位动态码持续枚举
     */
    TOTP_VERIFY("totp-verify", 10, 0.2, 10, 0.2, 5, 0.05),
    /**
     * 解绑登录令牌（TOTP）接口：敏感操作，账号维度从严，防动态码暴力尝试
     */
    TOTP_UNBIND("totp-unbind", 10, 0.2, 10, 0.2, 5, 0.05),
    /**
     * 新增超管账号接口：敏感操作（校验操作者本人动态码），账号维度从严，防动态码暴力尝试
     */
    TOTP_ADMIN_ADD("totp-admin-add", 10, 0.2, 10, 0.2, 5, 0.05),
    /**
     * 分享页匿名写接口（新增/上传，非分享上下文不触发）：同一IP可能是同网多人扫码，IP维度取宽松兜底，
     * 设备维度（browserId指纹）从严防单机刷写；账号维度不适用
     */
    SHARE_SUBMIT("share-submit", 100, 2, 30, 0.5, 0, 0),
    /**
     * 配置同步接收接口（auth/preview/apply）：接收端凭据含超管口令与动态码，
     * IP 维度从严防口令爆破，账号维度按凭据认证场景收紧，设备维度不适用
     */
    CONFIG_SYNC("config-sync", 10, 0.2, 0, 0, 5, 0.05);

    /**
     * 场景标识：用作缓存key的场景段与配置key的场景段
     */
    private final String keyName;
    /**
     * IP维度默认桶容量：同一IP瞬时最多可连续通过的请求数（桶最多攒的令牌数）
     */
    private final int ipCapacity;
    /**
     * IP维度默认每秒补充速率（个/秒）：同一IP的长期平均放行速度，如0.05=每20秒回填1枚
     */
    private final double ipRate;
    /**
     * 设备维度默认桶容量：同一设备（browserId指纹）瞬时最多可连续通过的请求数
     */
    private final int devCapacity;
    /**
     * 设备维度默认每秒补充速率（个/秒）：同一设备的长期平均放行速度
     */
    private final double devRate;
    /**
     * 账号维度默认桶容量：同一账号瞬时最多可连续通过的请求数
     */
    private final int accCapacity;
    /**
     * 账号维度默认每秒补充速率（个/秒）：同一账号的长期平均放行速度
     */
    private final double accRate;

    RateLimitScene(String keyName, int ipCapacity, double ipRate, int devCapacity, double devRate,
                   int accCapacity, double accRate) {
        this.keyName = keyName;
        this.ipCapacity = ipCapacity;
        this.ipRate = ipRate;
        this.devCapacity = devCapacity;
        this.devRate = devRate;
        this.accCapacity = accCapacity;
        this.accRate = accRate;
    }

    /**
     * 获取指定维度的默认桶容量
     *
     * @param dim 限流维度
     * @return 默认桶容量
     */
    public int defaultCapacity(RateLimitDim dim) {
        return switch (dim) {
            case IP -> ipCapacity;
            case DEVICE -> devCapacity;
            case ACCOUNT -> accCapacity;
        };
    }

    /**
     * 获取指定维度的默认每秒补充速率
     *
     * @param dim 限流维度
     * @return 默认每秒补充速率（个/秒）
     */
    public double defaultRate(RateLimitDim dim) {
        return switch (dim) {
            case IP -> ipRate;
            case DEVICE -> devRate;
            case ACCOUNT -> accRate;
        };
    }
}
