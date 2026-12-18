package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 同步操作者：接收端超管认证通过后的执行人身份。
 * <p>
 * 只承载超管主键与账号，不建立登录会话；执行落库时用于把审计字段归属到正式区超管，
 * 而不是搬运测试区的原始审计信息。
 */
@Data
public class SyncOperator {
    /**
     * 超管主键（sys_admin.id，落库审计字段 createBy/updateBy 取该值）
     */
    private Long adminId;
    /**
     * 超管账号（同步记录留痕使用）
     */
    private String account;
    /**
     * 令牌签发时绑定的首个调用来源 IP（checkToken 时比对，不一致即作废）
     */
    private String clientIp;
    /**
     * 令牌签发时绑定的调用方 UA 哈希（与 IP 一起构成来源指纹）
     */
    private String clientUaHash;
    /**
     * 令牌绝对到期时间（epoch 毫秒）：不接受滑动续期，到期即失效
     */
    private Long expireAt;
    /**
     * 本次调用轮换出的新令牌。
     * <p>只随响应返回给调用方，不写入缓存（缓存里保存的是不含该字段的操作者副本），
     * 因此旧令牌在使用后立即失效、无法重复使用。</p>
     */
    private String token;

    /**
     * 构造操作者
     *
     * @param adminId 超管主键
     * @param account 超管账号
     * @return 操作者
     */
    public static SyncOperator of(Long adminId, String account) {
        var operator = new SyncOperator();
        operator.setAdminId(adminId);
        operator.setAccount(account);
        return operator;
    }

    /**
     * 复制来源绑定信息（不含轮换令牌），用于签发新令牌时沿用原绑定与绝对到期时间
     *
     * @return 绑定了相同来源与到期时间的操作者副本
     */
    public SyncOperator copyBinding() {
        var copy = of(adminId, account);
        copy.setClientIp(clientIp);
        copy.setClientUaHash(clientUaHash);
        copy.setExpireAt(expireAt);
        return copy;
    }
}
