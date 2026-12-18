package com.openloom.core.json;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 内部 JSON 双库契约：Jackson 3 实现输出必须与迁移前 snack4 golden 逐字符相等。
 *
 * <p>golden 由迁移前的实现一次性生成并固化在 {@code src/test/resources/json-golden.json}，
 * 覆盖数字、日期时间、枚举、null 省略、空集合、字段顺序与注解语义。</p>
 *
 */
public class JsonDualCompatTest {

    @Test
    @SuppressWarnings("unchecked")
    void matchesSnack4Golden() throws Exception {
        Map<String, String> golden;
        try (InputStream in = JsonDualCompatTest.class.getResourceAsStream("/json-golden.json")) {
            assertNotNull(in, "缺少 golden 资源 json-golden.json");
            golden = JsonUtils.deserialize(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertFalse(golden.isEmpty(), "golden 用例为空");
        JsonGoldenFixture.all().forEach((name, value) -> {
            String expected = golden.get(name);
            assertNotNull(expected, "golden 缺少用例：" + name);
            assertEquals(expected, JsonUtils.serialize(value), "用例[" + name + "]输出与 golden 不一致");
        });
    }
}