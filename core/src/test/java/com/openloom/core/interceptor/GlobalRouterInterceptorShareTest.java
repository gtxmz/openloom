package com.openloom.core.interceptor;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分享路径白名单默认值测试：schema 接口必须参与分享身份识别（旧分享壳仍带头调用），移除即重新开口子。
 * 白名单已下沉到配置层，默认值定义在 admin 模块的 app.yml。
 */
class GlobalRouterInterceptorShareTest {
    @Test
    void shareWhitelistContainsSchemaPath() throws IOException {
        var appYml = Files.readString(Path.of("..", "admin", "src", "main", "resources", "app.yml"));
        var line = appYml.lines()
                .map(String::trim)
                .filter(text -> text.startsWith("share-read-whitelist:"))
                .findFirst()
                .orElse("");
        assertTrue(line.contains("/dyPage/getSchema"), "分享路径白名单默认值必须包含 /dyPage/getSchema");
    }
}
