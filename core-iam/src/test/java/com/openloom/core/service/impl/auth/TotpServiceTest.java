package com.openloom.core.service.impl.auth;

import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.UserEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.auth.TotpService;

/**
 * 登录令牌（TOTP）服务判定逻辑测试。
 *
 * <p>覆盖登录验证开关的判定语义：已绑定令牌且开关未关闭才需要登录二次验证；
 * 存量数据的开关为NULL（早于开关字段的绑定记录）必须视为开启。</p>
 */
class TotpServiceTest {
    /**
     * 直接new即可：isLoginRequired(UserEntity)为纯判定逻辑，不依赖任何注入组件
     */
    private final TotpService totpService = new TotpService();

    @Test
    void loginRequiredOnlyWhenBoundAndNotDisabled() {
        // 未绑定（无密钥）：不需要二次验证
        assertFalse(totpService.isLoginRequired(user(null, null)));
        assertFalse(totpService.isLoginRequired(user("", true)));
        // 已绑定且开关开启：需要二次验证
        assertTrue(totpService.isLoginRequired(user("SECRET", true)));
        // 已绑定但开关关闭：不需要二次验证
        assertFalse(totpService.isLoginRequired(user("SECRET", false)));
        // 空实体：不需要
        assertFalse(totpService.isLoginRequired((UserEntity) null));
    }

    @Test
    void nullSwitchTreatedAsEnabledForLegacyRows() {
        // 存量数据开关为NULL（开关字段上线前的绑定记录）视为开启
        assertTrue(totpService.isLoginRequired(user("SECRET", null)));
    }

    /**
     * 构造带令牌密钥与开关的用户实体
     *
     * @param secret  令牌密钥（Base32编码）
     * @param enabled 登录验证开关
     * @return 用户实体
     */
    private SysUserEntity user(String secret, Boolean enabled) {
        var user = new SysUserEntity();
        user.setTotpSecret(secret);
        user.setTotpLoginEnabled(enabled);
        return user;
    }
}
