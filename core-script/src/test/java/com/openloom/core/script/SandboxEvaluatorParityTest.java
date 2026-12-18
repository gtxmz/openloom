package com.openloom.core.script;

import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.Execable;
import org.noear.liquor.eval.Exprs;
import org.noear.liquor.eval.ParamSpec;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 沙箱评估器与 Liquor 原生评估器的行为对照测试：钉住模板复刻的兼容面。
 * <p>
 * 平台脚本行为依赖 Liquor 的编译契约（表达式/语句两种模式、参数绑定协议、缓存语义），
 * 复刻实现若在这些面上漂移，会表现为存量脚本静默行为变化——此处以同输入同输出直接对照。
 */
class SandboxEvaluatorParityTest {

    @Test
    void expressionResultMatchesLiquor() {
        //表达式模式（无分号）：自动前置 return
        String code = "n * 2 + 1";
        Object expected = Exprs.eval(new CodeSpec(code).parameters(new ParamSpec("n", Integer.class)),
                Map.of("n", 21));
        Object actual = OpenloomScripts.evalExpression(ScriptScene.CONFIG_VALIDATE,
                new CodeSpec(code).parameters(new ParamSpec("n", Integer.class)), Map.of("n", 21));
        assertEquals(expected, actual);
        assertEquals(43, actual);
    }

    @Test
    void statementWithReturnTypeMatchesLiquor() {
        //语句模式（含分号）：按申明返回类型生成 execDo 签名
        String code = "int total = 0; for (int i = 1; i <= 10; i++) { total += i; } return total;";
        Object expected = Exprs.eval(new CodeSpec(code).returnType(Integer.class));
        Object actual = OpenloomScripts.eval(ScriptScene.CONFIG_VALIDATE,
                new CodeSpec(code).returnType(Integer.class), Map.of());
        assertEquals(expected, actual);
        assertEquals(55, actual);
    }

    @Test
    void parameterBindingMatchesLiquor() {
        //参数绑定协议：显式声明集按名从上下文强转
        String code = "s.length() + n";
        Object expected = Exprs.eval(new CodeSpec(code)
                .parameters(new ParamSpec("s", String.class), new ParamSpec("n", Integer.class)),
                Map.of("s", "hello", "n", 37));
        Object actual = OpenloomScripts.evalExpression(ScriptScene.CONFIG_VALIDATE, new CodeSpec(code)
                .parameters(new ParamSpec("s", String.class), new ParamSpec("n", Integer.class)),
                Map.of("s", "hello", "n", 37));
        assertEquals(expected, actual);
        assertEquals(42, actual);
    }

    @Test
    void cachedCompileReturnsSameInstanceLikeLiquor() {
        //等值申明（code + parameters + returnType）命中缓存
        String code = "1 + 1";
        Execable first = OpenloomScripts.compileExpression(new CodeSpec(code));
        Execable second = OpenloomScripts.compileExpression(new CodeSpec(code));
        assertSame(first, second);
        assertEquals(2, first.exec());
        //Liquor 原生同语义
        assertSame(Exprs.compile(new CodeSpec("2 + 2")), Exprs.compile(new CodeSpec("2 + 2")));
    }

    @Test
    void uncachedCompileReturnsNewInstanceLikeLiquor() {
        //非缓存模式每次编译生成新实例（临时类加载器轮换路径）
        String code = "3 + 3";
        Execable first = OpenloomScripts.compileExpression(new CodeSpec(code).cached(false));
        Execable second = OpenloomScripts.compileExpression(new CodeSpec(code).cached(false));
        assertNotSame(first, second);
        assertEquals(first.exec(), second.exec());
        assertEquals(6, first.exec());
    }
}
