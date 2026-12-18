package com.openloom.core.startup;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 企业微信模块自带种子资源合法性测试。
 *
 * <p>钉住初始化器依赖的资源结构与关键业务键：菜单父子引用闭合、配置键、接口配置编码；
 * 资源损坏或误删会静默导致模块种子补齐失效。</p>
 */
class WorkWeChatSeedResourceTest {

    @Test
    void menuSeedContainsClosedHierarchy() {
        List<Map<String, Object>> rows = readRows("sys_menu.json");
        assertEquals(6, rows.size());
        Set<String> ids = rows.stream().map(r -> String.valueOf(r.get("id"))).collect(Collectors.toSet());
        assertTrue(ids.containsAll(Set.of(
                "470884542812520451", "470884542812520962", "470884542812520963", "470884542812521474",
                "470884542812520452", "470884542812520453")));
        Map<String, String> parentById = rows.stream().collect(Collectors.toMap(
                r -> String.valueOf(r.get("id")), r -> String.valueOf(r.get("parentId"))));
        assertEquals("470884542812520451", parentById.get("470884542812520962"));
        assertEquals("470884542812520451", parentById.get("470884542812520963"));
        assertEquals("470884542812520451", parentById.get("470884542812521474"));
        assertEquals("470884542812520452", parentById.get("470884542812520453"));
    }

    @Test
    void configSeedContainsWorkWxLogExp() {
        List<Map<String, Object>> rows = readRows("sys_config.json");
        assertEquals(1, rows.size());
        assertEquals("open-loom.log.workwxLogExp", rows.getFirst().get("key"));
        assertEquals("90", rows.getFirst().get("value"));
    }

    @Test
    void apiConfigSeedContainsWorkWxCalls() {
        List<Map<String, Object>> rows = readRows("sys_api_config.json");
        assertEquals(5, rows.size());
        Set<String> codes = rows.stream().map(r -> String.valueOf(r.get("code"))).collect(Collectors.toSet());
        assertEquals(Set.of(
                "getWorkWeChatToken", "workWeChatUploadMedia", "workWeChatRecallMsg",
                "workWeChatSendMsg", "workWeChatUploadImage"), codes);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> readRows(String fileName) {
        String path = "workwx/seed/" + fileName;
        try (InputStream in = WorkWeChatSeedResourceTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "种子资源不存在：" + path);
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object root = JsonUtils.deserialize(json);
            assertTrue(root instanceof Map<?, ?>, "种子文件格式错误：" + path);
            Object rows = ((Map<?, ?>) root).get("rows");
            assertTrue(rows instanceof List<?>, "种子文件缺少 rows：" + path);
            return ((List<?>) rows).stream()
                    .map(item -> (Map<String, Object>) item)
                    .toList();
        } catch (Exception e) {
            throw new IllegalStateException("读取种子文件失败：" + path, e);
        }
    }
}
