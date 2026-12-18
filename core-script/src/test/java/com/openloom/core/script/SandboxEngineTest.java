package com.openloom.core.script;

import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本沙箱引擎集成测试：钉住编译执行、危险方法硬拒、超时中断三条主链路的端到端行为。
 * <p>
 * 类引用白名单取消后，本类不再验证"白名单外类被拒绝"，而是验证 BytecodeGuard 的
 * 危险方法硬拒与超时插桩仍然生效。
 */
class SandboxEngineTest {

    @Test
    void executesNormalScript() {
        //覆盖：代码内 import 抽取、for 循环回边插桩、lambda/方法引用/字符串拼接三处 indy
        var result = OpenloomScripts.eval(ScriptScene.BIZ, new CodeSpec("""
                import java.util.List;
                import java.util.stream.Collectors;

                var total = 0;
                for (int i = 0; i < 100; i++) { total += i; }
                var joined = List.of("a", "b", "c").stream().map(String::toUpperCase).collect(Collectors.joining("-"));
                return joined + ":" + total;
                """).returnType(Object.class), Map.of());
        assertEquals("A-B-C:4950", result);
    }

    @Test
    void allowsClassReferenceOutsideWhitelist() {
        //类引用白名单已取消：脚本可引用并实例化白名单外的类
        var result = OpenloomScripts.eval(ScriptScene.BIZ, new CodeSpec("""
                import java.io.File;

                return new File("/tmp/demo").getPath();
                """).returnType(String.class), Map.of());
        assertTrue(result instanceof String);
        assertTrue(((String) result).endsWith("tmp" + java.io.File.separator + "demo"), "实际路径：" + result);
    }

    @Test
    void allowsClassReferenceWithoutImport() {
        //绕开 import 用全限定名引用同样放行
        var result = OpenloomScripts.eval(ScriptScene.BIZ,
                new CodeSpec("return new java.io.File(\"/tmp/demo\").getPath();").returnType(String.class), Map.of());
        assertTrue(result instanceof String);
        assertTrue(((String) result).endsWith("tmp" + java.io.File.separator + "demo"), "实际路径：" + result);
    }

    @Test
    void stillRejectsDangerousInvocation() {
        //危险方法硬拒仍生效：System.exit 被 BytecodeGuard 拦截
        var ex = assertThrows(ScriptSecurityException.class, () -> OpenloomScripts.eval(ScriptScene.BIZ,
                new CodeSpec("java.lang.System.exit(0);"), Map.of()));
        assertTrue(ex.getMessage().contains("System.exit"), ex.getMessage());
    }

    @Test
    void interruptsInfiniteLoop() {
        //回边检查点中断死循环；耗时下界取宽松值（首轮编译约1~2秒也消耗同一超时预算）
        long start = System.nanoTime();
        var ex = assertThrows(ScriptTimeoutException.class, () -> OpenloomScripts.eval(ScriptScene.CONFIG_VALIDATE,
                new CodeSpec("int i = 0; while (true) { i++; }"), Map.of()));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs >= 1000, "中断过快，疑似未到超时阈值：" + elapsedMs + "ms");
        assertTrue(elapsedMs < 60_000, "中断失效，疑似挂起：" + elapsedMs + "ms");
        assertEquals("CONFIG_VALIDATE", ex.getSceneName());
    }
}
