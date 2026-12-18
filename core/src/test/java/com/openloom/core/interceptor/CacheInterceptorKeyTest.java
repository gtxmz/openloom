package com.openloom.core.interceptor;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 自动缓存键生成测试：定界歧义、null 哨兵与数组内容化。
 */
class CacheInterceptorKeyTest {
    @Test
    void delimiterInArgumentsDoesNotCollide() throws NoSuchMethodException {
        Method method = Sample.class.getMethod("demo", String.class, String.class, String.class);
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("a", "x");
        first.put("b", "y");
        first.put("c", "z|c_w");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", "x");
        second.put("b", "y|c_z");
        second.put("c", "w");

        assertNotEquals(CacheInterceptor.buildKey(method, first), CacheInterceptor.buildKey(method, second),
                "参数值内拼接符不应造成缓存键碰撞");
    }

    @Test
    void nullArgumentDiffersFromLiteralNull() throws NoSuchMethodException {
        Method method = Sample.class.getMethod("demo", String.class, String.class, String.class);
        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("a", null);
        withNull.put("b", "v");
        withNull.put("c", "w");
        Map<String, Object> withText = new LinkedHashMap<>();
        withText.put("a", "null");
        withText.put("b", "v");
        withText.put("c", "w");

        assertNotEquals(CacheInterceptor.buildKey(method, withNull), CacheInterceptor.buildKey(method, withText),
                "null 参数与字符串 \"null\" 应生成不同键");
    }

    @Test
    void arrayArgumentsUseContent() throws NoSuchMethodException {
        Method method = Sample.class.getMethod("demoArray", long[].class);
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("ids", new long[]{1, 2});
        Map<String, Object> same = new LinkedHashMap<>();
        same.put("ids", new long[]{1, 2});
        Map<String, Object> other = new LinkedHashMap<>();
        other.put("ids", new long[]{1, 3});

        assertEquals(CacheInterceptor.buildKey(method, first), CacheInterceptor.buildKey(method, same),
                "内容相同的数组应生成相同键");
        assertNotEquals(CacheInterceptor.buildKey(method, first), CacheInterceptor.buildKey(method, other),
                "内容不同的数组应生成不同键");
    }

    @SuppressWarnings("unused")
    private static class Sample {
        public String demo(String a, String b, String c) {
            return "";
        }

        public String demoArray(long[] ids) {
            return "";
        }
    }
}
