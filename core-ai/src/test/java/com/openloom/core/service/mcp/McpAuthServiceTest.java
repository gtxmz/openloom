package com.openloom.core.service.mcp;

import com.openloom.core.domain.mcp.McpKeyDTO;
import com.openloom.core.domain.user.SysUserEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * MCP 端点鉴权分支测试：密钥状态、来源 IP、归属账号三道校验的全部放行/拒绝组合。
 *
 * <p>鉴权链路的四步（密钥有效 → 服务可用 → 归属账号可用 → IP 允许）中，除服务查询外均为纯判定，
 * 这里逐分支钉死错误码，避免改密钥体系时把「禁用/过期/IP 不符/归属停用」任何一条静默放开。</p>
 */
class McpAuthServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 27, 12, 0);

    private static McpKeyDTO key(Boolean enable, LocalDateTime overdueTime) {
        var key = new McpKeyDTO();
        key.setEnable(enable);
        key.setOverdueTime(overdueTime);
        return key;
    }

    private static SysUserEntity owner(Boolean enable, LocalDateTime overdueTime) {
        var user = new SysUserEntity();
        user.setEnable(enable);
        user.setOverdueTime(overdueTime);
        return user;
    }

    private static McpException code(Runnable action, int expected) {
        var e = assertThrows(McpException.class, action::run);
        assertEquals(expected, e.getCode());
        return e;
    }

    // ==================== 密钥状态 ====================

    @Test
    void keyDisabledRejected() {
        code(() -> McpAuthService.assertKeyUsable(key(false, null), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void keyEnableNullRejected() {
        code(() -> McpAuthService.assertKeyUsable(key(null, null), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void keyOverdueRejected() {
        code(() -> McpAuthService.assertKeyUsable(key(true, NOW.minusSeconds(1)), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void keyOverdueEqualsNowRejected() {
        code(() -> McpAuthService.assertKeyUsable(key(true, NOW), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void keyLongTermOrFuturePasses() {
        assertDoesNotThrow(() -> McpAuthService.assertKeyUsable(key(true, null), NOW));
        assertDoesNotThrow(() -> McpAuthService.assertKeyUsable(key(true, NOW.plusSeconds(1)), NOW));
    }

    // ==================== 来源 IP ====================

    @Test
    void ipUnrestrictedWhenWhitelistEmpty() {
        assertDoesNotThrow(() -> McpAuthService.assertIpAllowed(null, "10.0.0.1"));
        assertDoesNotThrow(() -> McpAuthService.assertIpAllowed(List.of(), "10.0.0.1"));
        assertDoesNotThrow(() -> McpAuthService.assertIpAllowed(null, null));
    }

    @Test
    void ipInWhitelistPasses() {
        assertDoesNotThrow(() -> McpAuthService.assertIpAllowed(List.of("10.0.0.1", "10.0.0.2"), "10.0.0.2"));
    }

    @Test
    void ipNotInWhitelistRejected() {
        code(() -> McpAuthService.assertIpAllowed(List.of("10.0.0.1"), "10.0.0.2"), McpErrors.FORBIDDEN);
    }

    @Test
    void ipUnknownRejectedWhenWhitelistSet() {
        code(() -> McpAuthService.assertIpAllowed(List.of("10.0.0.1"), null), McpErrors.FORBIDDEN);
    }

    // ==================== 归属账号 ====================

    @Test
    void ownerMissingRejected() {
        code(() -> McpAuthService.assertOwner(null, NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void ownerDisabledRejected() {
        code(() -> McpAuthService.assertOwner(owner(false, null), NOW), McpErrors.UNAUTHORIZED);
        code(() -> McpAuthService.assertOwner(owner(null, null), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void ownerOverdueRejected() {
        code(() -> McpAuthService.assertOwner(owner(true, NOW.minusSeconds(1)), NOW), McpErrors.UNAUTHORIZED);
    }

    @Test
    void ownerValidPasses() {
        assertDoesNotThrow(() -> McpAuthService.assertOwner(owner(true, null), NOW));
        assertDoesNotThrow(() -> McpAuthService.assertOwner(owner(true, NOW.plusDays(1)), NOW));
    }
}