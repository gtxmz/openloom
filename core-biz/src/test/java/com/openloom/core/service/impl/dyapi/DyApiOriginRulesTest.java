package com.openloom.core.service.impl.dyapi;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态接口执行权限判定测试：HTTP 入口按接口权限点校验，MCP 密钥调用只认密钥授权清单。
 *
 * <p>权限点校验是 HTTP 入口的访问控制；MCP 调用的工具可见性与可调性已由密钥授权清单决定，
 * 这里钉死两个入口的判定分支，避免后续改动把 MCP 重新拉回权限点校验或让 HTTP 放开校验。</p>
 */
class DyApiOriginRulesTest {

    @Test
    void httpModeChecksPerms() {
        assertTrue(DynamicApiService.shouldCheckPerms(false, List.of("sys:user:list")));
    }

    @Test
    void httpModeSkipsWhenPermsEmpty() {
        assertFalse(DynamicApiService.shouldCheckPerms(false, null));
        assertFalse(DynamicApiService.shouldCheckPerms(false, List.of()));
    }

    @Test
    void mcpModeNeverChecksPerms() {
        assertFalse(DynamicApiService.shouldCheckPerms(true, List.of("sys:user:list")));
    }

    @Test
    void mcpModeSkipsWhenPermsEmpty() {
        assertFalse(DynamicApiService.shouldCheckPerms(true, null));
        assertFalse(DynamicApiService.shouldCheckPerms(true, List.of()));
    }
}