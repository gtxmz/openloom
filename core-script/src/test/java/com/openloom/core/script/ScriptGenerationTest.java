package com.openloom.core.script;

import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 分代类加载器测试：同一记录同一版本复用一代、改内容换新代、旧代可被卸载、无身份路径不建代。
 * <p>
 * 装旧代撤场的用例依赖类卸载，需 GC 且类加载器不可达（G1 默认开启类卸载）；
 * 若 JVM 参数关闭了类卸载（-XX:-ClassUnloading），该用例会失败，属环境配置问题。
 */
class ScriptGenerationTest {

    private static final ScriptScene SCENE = ScriptScene.CONFIG_VALIDATE;

    private static SandboxEvaluator evaluator() {
        return new SandboxEvaluator(ScriptGenerationTest.class.getClassLoader());
    }

    private static CodeSpec code(String source) {
        return new CodeSpec(source).returnType(Object.class);
    }

    @Test
    void sameIdentitySameVersionReusesGeneration() {
        var evaluator = evaluator();
        var identity = ScriptIdentity.of("sys_test", 1L, "content", 1);
        var first = evaluator.resolve(code("1 + 1"), identity);
        var second = evaluator.resolve(code("1 + 1"), identity);
        assertSame(first, second);
        assertSame(first.getClass().getClassLoader(), second.getClass().getClassLoader());
        assertEquals(1, evaluator.generationCount());
    }

    @Test
    void sameIdentityNewVersionSwitchesGenerationAndOldLoaderBecomesCollectable() throws Exception {
        var evaluator = evaluator();
        var first = evaluator.resolve(code("2 + 2"), ScriptIdentity.of("sys_test", 2L, "content", 1));
        WeakReference<ClassLoader> oldLoader = new WeakReference<>(first.getClass().getClassLoader());
        first = null;
        var second = evaluator.resolve(code("3 + 3"), ScriptIdentity.of("sys_test", 2L, "content", 2));
        assertNotSame(oldLoader.get(), second.getClass().getClassLoader());
        for (int i = 0; i < 30 && oldLoader.get() != null; i++) {
            System.gc();
            Thread.sleep(100);
        }
        assertNull(oldLoader.get(), "旧代类加载器应在 GC 后卸载");
        assertEquals(1, evaluator.generationCount());
    }

    @Test
    void differentIdentitySameContentUsesDifferentLoaders() {
        var evaluator = evaluator();
        var first = evaluator.resolve(code("4 + 4"), ScriptIdentity.of("sys_test", 3L, "content"));
        var second = evaluator.resolve(code("4 + 4"), ScriptIdentity.of("sys_test", 4L, "content"));
        assertNotSame(first.getClass().getClassLoader(), second.getClass().getClassLoader());
        assertEquals(2, evaluator.generationCount());
    }

    @Test
    void identitylessExecutionDoesNotCreateGeneration() {
        var evaluator = evaluator();
        assertEquals(2, evaluator.eval(SCENE, code("1 + 1"), Map.of()));
        assertEquals(0, evaluator.generationCount());
    }

    @Test
    void identityExecutionEvaluatesAndRecordsGeneration() {
        var evaluator = evaluator();
        var identity = ScriptIdentity.of("sys_test", 5L, "content", 1);
        assertEquals(10, evaluator.eval(SCENE, code("5 + 5"), Map.of(), null, identity));
        assertEquals(1, evaluator.generationCount());
    }

    @Test
    void generationsAreIsolatedPerEvaluator() {
        var plain = evaluator();
        var restricted = new SandboxEvaluator(ScriptGenerationTest.class.getClassLoader(), Set.of("java.util.Random"));
        plain.eval(SCENE, code("6 + 6"), Map.of(), null, ScriptIdentity.of("sys_test", 6L, "content", 1));
        assertEquals(1, plain.generationCount());
        assertEquals(0, restricted.generationCount());
        restricted.eval(SCENE, code("7 + 7"), Map.of(), null, ScriptIdentity.of("sys_test", 7L, "content", 1));
        assertEquals(1, plain.generationCount());
        assertEquals(1, restricted.generationCount());
        //禁用规则随实例生效：受限实例拒绝被禁类，普通实例放行
        assertDoesNotThrowPlain(plain);
        assertThrows(RuntimeException.class,
                () -> restricted.eval(SCENE, code("new java.util.Random().nextInt()"), Map.of(), null,
                        ScriptIdentity.of("sys_test", 8L, "content", 1)));
    }

    @Test
    void compileFailureDoesNotCreateGenerationAndLaterValidContentSucceeds() {
        var evaluator = evaluator();
        var identity = ScriptIdentity.of("sys_test", 9L, "content", 1);
        assertThrows(RuntimeException.class,
                () -> evaluator.resolve(new CodeSpec("return notExistsSymbol;").returnType(Object.class), identity));
        assertEquals(0, evaluator.generationCount());
        assertEquals(12, evaluator.eval(SCENE, code("6 + 6"), Map.of(), null, identity));
        assertEquals(1, evaluator.generationCount());
    }

    @Test
    void concurrentFirstExecutionCreatesSingleGeneration() throws Exception {
        var evaluator = evaluator();
        var identity = ScriptIdentity.of("sys_test", 10L, "content", 1);
        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Object>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return evaluator.resolve(code("7 + 7"), identity).exec(Map.of());
                }));
            }
            start.countDown();
            for (var future : futures) {
                assertEquals(14, future.get());
            }
            assertEquals(1, evaluator.generationCount());
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertDoesNotThrowPlain(SandboxEvaluator evaluator) {
        assertEquals(0, evaluator.eval(SCENE, code("new java.util.Random().nextInt(1) * 0"), Map.of()));
    }
}