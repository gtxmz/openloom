package com.openloom.core.cache;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存标签登记表测试：成员格式、类型校验、标签白名单、大小写隔离与世代防复活。
 */
class OpenloomCacheTagsTest {
    private final FakeCacheService cacheService = new FakeCacheService();

    private static final String TAG = "cache:test:tag";

    @SuppressWarnings("unused")
    private List<String> stringList;

    @SuppressWarnings("unused")
    private List<Integer> intList;

    @Test
    void addRegistersKeyWithTypeName() {
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:v1", 3600, "java.lang.String");

        assertEquals(List.of("sys_cache:test:v1::java.lang.String"), members(), "集合成员应为 业务键::类型名");
    }

    @Test
    void removeDeletesRegisteredKeysAndSet() {
        cacheService.store("sys_cache:test:v1", "a", 3600);
        cacheService.store("sys_cache:test:v2", "b", 3600);
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:v1", 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:v2", 3600, "java.lang.String");

        OpenloomCacheTags.remove(cacheService, TAG);

        assertNull(cacheService.getString("sys_cache:test:v1"), "标签下值键应被删除");
        assertNull(cacheService.getString("sys_cache:test:v2"), "标签下值键应被删除");
        assertTrue(members().isEmpty(), "集合应被删除");
    }

    @Test
    void duplicateAddDoesNotGrowSet() {
        String key = "sys_cache:test:dup";
        cacheService.store(key, "v", 3600);
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");

        assertEquals(1, members().size(), "同键重复登记不应增长");
    }

    @Test
    void invalidTagIsRejected() {
        cacheService.store("sys_cache:test:star", "v", 3600);
        OpenloomCacheTags.add(cacheService, "bad*tag", "sys_cache:test:star", 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, "bad tag", "sys_cache:test:star", 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, "bad,tag", "sys_cache:test:star", 3600, "java.lang.String");

        assertTrue(cacheService.setMembers("@bad*tag").isEmpty(), "含通配符的标签应被拒绝");
        OpenloomCacheTags.remove(cacheService, "bad tag");
        assertNotNull(cacheService.getString("sys_cache:test:star"), "非法标签操作不应影响值键");
    }

    @Test
    void tagsAreCaseSensitive() {
        cacheService.store("sys_cache:test:lower", "v", 3600);
        cacheService.store("sys_cache:test:upper", "v", 3600);
        OpenloomCacheTags.add(cacheService, "cache:test:tag", "sys_cache:test:lower", 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, "CACHE:TEST:TAG", "sys_cache:test:upper", 3600, "java.lang.String");

        OpenloomCacheTags.remove(cacheService, "cache:test:tag");

        assertNull(cacheService.getString("sys_cache:test:lower"), "小写标签下的值键应被删除");
        assertNotNull(cacheService.getString("sys_cache:test:upper"), "大小写不同的标签应互不影响");
    }

    @Test
    void updateSkipsTypeMismatch() throws NoSuchFieldException {
        String key = "sys_cache:test:typed";
        Type stringListType = fieldType("stringList");
        Type intListType = fieldType("intList");
        cacheService.store(key, List.of("old"), 3600);
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, stringListType.getTypeName());

        OpenloomCacheTags.update(cacheService, TAG, List.of(1), 3600, intListType);

        assertEquals(List.of("old"), cacheService.get(key, List.class), "类型不一致时不应更新");

        OpenloomCacheTags.update(cacheService, TAG, List.of("new"), 3600, stringListType);

        assertEquals(List.of("new"), cacheService.get(key, List.class), "类型一致时应更新");
    }

    @Test
    void updateNullDeletesRegisteredKey() {
        String key = "sys_cache:test:null";
        cacheService.store(key, "v", 3600);
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");

        OpenloomCacheTags.update(cacheService, TAG, null, 3600, String.class);

        assertNull(cacheService.getString(key), "null 值应删除已登记的缓存键");
    }

    @Test
    void legacyEntryWithoutSeparatorIsIgnored() {
        String key = "sys_cache:test:legacy";
        String unregistered = "sys_cache:test:legacy_unregistered";
        cacheService.store(key, "v", 3600);
        cacheService.store(unregistered, "old", 3600);
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");
        cacheService.setAdd("@" + TAG, List.of(unregistered), 3600);

        OpenloomCacheTags.remove(cacheService, TAG);

        assertNull(cacheService.getString(key), "正常条目应按标签失效");
        assertNotNull(cacheService.getString(unregistered), "无分隔符的脏条目应跳过而不误删");
    }

    private List<String> members() {
        return cacheService.setMembers("@" + TAG);
    }

    private Type fieldType(String name) throws NoSuchFieldException {
        return OpenloomCacheTagsTest.class.getDeclaredField(name).getGenericType();
    }
}
