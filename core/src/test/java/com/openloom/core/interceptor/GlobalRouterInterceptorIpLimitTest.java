package com.openloom.core.interceptor;

import com.openloom.common.exception.IPNotAllowedException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IP白名单判定测试：严格模式用于免登录取流接口，任何fail-open都等同于对全网开放文件读取。
 */
class GlobalRouterInterceptorIpLimitTest {

    private static final String WHITELIST = "^10\\.250\\.250\\.101$";

    @Test
    void strictRejectsWhenWhitelistMissing() {
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(null, "10.250.250.101", true));
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed("", "10.250.250.101", true));
    }

    @Test
    void strictRejectsWhenIpUnresolvable() {
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, null, true));
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "", true));
    }

    @Test
    void strictRejectsLoopbackNotInWhitelist() {
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "127.0.0.1", true));
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "0:0:0:0:0:0:0:1", true));
    }

    @Test
    void strictRejectsMismatchedIp() {
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "10.250.250.102", true));
    }

    @Test
    void strictAllowsWhitelistedIp() {
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "10.250.250.101", true));
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed("^127\\.0\\.0\\.1$", "127.0.0.1", true));
    }

    @Test
    void looseKeepsLoginIpLimitSemantics() {
        // 未配置即不限制
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(null, "8.8.8.8", false));
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed("", "8.8.8.8", false));
        // IP不可解析时放行
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, null, false));
        // 回环地址无条件放行
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "127.0.0.1", false));
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "0:0:0:0:0:0:0:1", false));
        // 命中白名单放行，未命中拒绝
        assertDoesNotThrow(() -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "10.250.250.101", false));
        assertThrows(IPNotAllowedException.class, () -> GlobalRouterInterceptor.checkIpAllowed(WHITELIST, "8.8.8.8", false));
    }

    @Test
    void previewUrlIsReachableFromRestrictedSessions() throws IOException {
        assertTrue(readAppYmlWhitelist("path-whitelist").contains("/common/previewUrl"),
                "受限待办会话须能签发预览地址");
        assertTrue(readAppYmlWhitelist("share-read-whitelist").contains("/common/previewUrl"),
                "分享页须能签发预览地址");
    }

    @Test
    void previewSourceIsNotOpenedByPathWhitelist() throws IOException {
        // 取流接口的访问控制只依赖IP白名单，不得再经路径白名单额外开口
        assertFalse(readAppYmlWhitelist("path-whitelist").contains("/common/previewSource"));
        assertFalse(readAppYmlWhitelist("share-read-whitelist").contains("/common/previewSource"));
    }

    private static Set<String> readAppYmlWhitelist(String key) throws IOException {
        var appYml = Files.readString(Path.of("..", "admin", "src", "main", "resources", "app.yml"));
        var value = appYml.lines()
                .map(String::trim)
                .filter(text -> text.startsWith(key + ":"))
                .findFirst()
                .map(text -> text.substring(text.indexOf(':') + 1).trim().replace("\"", ""))
                .orElse("");
        return Set.of(value.split(","));
    }
}