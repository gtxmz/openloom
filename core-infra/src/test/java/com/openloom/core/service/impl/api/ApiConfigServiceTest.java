package com.openloom.core.service.impl.api;

import com.openloom.common.utils.HashUtils;
import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口请求脚本编译缓存指纹校验钉子（H1）：缓存条目必须与当前脚本 md5 一致才可复用，
 * 脚本被其他节点更新后缓存失效并重新编译，避免跨节点返回旧 CodeSpec。
 */
class ApiConfigServiceTest {
    private static final String SCRIPT_V1 = "return context.get('a');";
    private static final String SCRIPT_V2 = "return context.get('b');";
    private static final String EXPR_V1 = "1 + 1";
    private static final String EXPR_V2 = "2 + 2";
    private static final String MULTI_V1 = "var a = 1;\nint b = a + 1;";

    @Test
    void sameScriptHitsCacheEntry() {
        var cached = new ApiConfigService.CachedCodeSpec(HashUtils.md5(SCRIPT_V1), null);
        assertTrue(ApiConfigService.isCacheValid(cached, SCRIPT_V1));
    }

    @Test
    void updatedScriptInvalidatesCacheEntry() {
        //缓存由另一节点写入了旧脚本的 md5，本节点读到新脚本时必须判定失效
        var cached = new ApiConfigService.CachedCodeSpec(HashUtils.md5(SCRIPT_V1), null);
        assertFalse(ApiConfigService.isCacheValid(cached, SCRIPT_V2));
    }

    @Test
    void missingCacheEntryNeverHits() {
        assertFalse(ApiConfigService.isCacheValid(null, SCRIPT_V1));
    }

    @Test
    void resolveReusesSameCodeSpecWhenScriptUnchanged() throws Exception {
        var service = newService();
        CodeSpec first = service.resolveRequestScriptCodeSpec("api.a", EXPR_V1);
        CodeSpec second = service.resolveRequestScriptCodeSpec("api.a", EXPR_V1);

        assertNotNull(first);
        assertSame(first, second, "脚本未变化时应复用缓存的 CodeSpec 实例");
    }

    @Test
    void resolveRebuildsCodeSpecAfterScriptUpdatedByAnotherNode() throws Exception {
        var service = newService();
        CodeSpec oldSpec = service.resolveRequestScriptCodeSpec("api.a", EXPR_V1);
        CodeSpec newSpec = service.resolveRequestScriptCodeSpec("api.a", EXPR_V2);

        assertNotNull(oldSpec);
        assertNotNull(newSpec);
        assertNotSame(oldSpec, newSpec, "脚本被其他节点更新后必须重新编译新 CodeSpec");
        assertEqualsScript(newSpec, EXPR_V2);
        assertSame(newSpec, service.resolveRequestScriptCodeSpec("api.a", EXPR_V2));
    }

    @Test
    void resolveCompilesMultilineScriptAndCachesByFingerprint() throws Exception {
        var service = newService();
        CodeSpec first = service.resolveRequestScriptCodeSpec("api.multi", MULTI_V1);
        assertNotNull(first);
        assertEqualsScript(first, MULTI_V1);
        assertSame(first, service.resolveRequestScriptCodeSpec("api.multi", MULTI_V1));
        assertNotSame(first, service.resolveRequestScriptCodeSpec("api.multi", "var a = 2;\nint b = a + 1;"));
    }

    @Test
    void resolveEmptyScriptReturnsNullAndRemovesCache() throws Exception {
        var service = newService();
        assertNotNull(service.resolveRequestScriptCodeSpec("api.a", EXPR_V1));
        assertTrue(service.cache().containsKey("api.a"));

        assertNull(service.resolveRequestScriptCodeSpec("api.a", ""));
        assertFalse(service.cache().containsKey("api.a"), "脚本清空时必须移除旧缓存");
        assertNull(service.resolveRequestScriptCodeSpec("api.a", null));
        assertFalse(service.cache().containsKey("api.a"));
    }

    private static void assertEqualsScript(CodeSpec spec, String script) throws Exception {
        Method codeGetter = CodeSpec.class.getMethod("getCode");
        var code = codeGetter.invoke(spec);
        org.junit.jupiter.api.Assertions.assertEquals(script, code);
    }

    private static final class TestService {
        private final ApiConfigService delegate;

        TestService(ApiConfigService delegate) {
            this.delegate = delegate;
        }

        CodeSpec resolveRequestScriptCodeSpec(String code, String script) {
            return delegate.resolveRequestScriptCodeSpec(code, script);
        }

        @SuppressWarnings("unchecked")
        Map<String, ApiConfigService.CachedCodeSpec> cache() throws Exception {
            var field = ApiConfigService.class.getDeclaredField("requestScriptCodeSpecCache");
            field.setAccessible(true);
            return (Map<String, ApiConfigService.CachedCodeSpec>) field.get(delegate);
        }
    }

    private static TestService newService() throws Exception {
        ApiConfigService service = allocate(ApiConfigService.class);
        Field cache = ApiConfigService.class.getDeclaredField("requestScriptCodeSpecCache");
        cache.setAccessible(true);
        cache.set(service, new ConcurrentHashMap<String, ApiConfigService.CachedCodeSpec>());
        return new TestService(service);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        var unsafeType = Class.forName("sun.misc.Unsafe");
        var theUnsafe = unsafeType.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        var unsafe = theUnsafe.get(null);
        var allocate = unsafeType.getMethod("allocateInstance", Class.class);
        return type.cast(allocate.invoke(unsafe, type));
    }
}
