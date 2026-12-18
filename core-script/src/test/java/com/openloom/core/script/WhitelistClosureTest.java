package com.openloom.core.script;

import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 沙箱闭包端到端测试：类引用白名单取消后，验证常用脚本能力仍可用、危险方法调用仍被硬拒。
 * <p>
 * 正向语料覆盖脚本日常（record/模式匹配/流/泛型/局部类/日期/数值/异常/枚举），
 * 负向语料覆盖 BytecodeGuard 指令级硬拒面（System.exit、Class.* 反射、parallelStream）。
 */
class WhitelistClosureTest {

    /**
     * 以表达式模式执行语料（未声明返回类型时按 Object 返回）
     *
     * @param code 脚本源码
     * @return 执行结果
     */
    private static Object runExpr(String code) {
        return OpenloomScripts.evalExpression(ScriptScene.CONFIG_VALIDATE, new CodeSpec(code), Map.of());
    }

    /**
     * 以语句模式执行语料（无返回值）
     *
     * @param code 脚本源码（须为含分号的完整语句）
     */
    private static void runVoid(String code) {
        OpenloomScripts.eval(ScriptScene.CONFIG_VALIDATE, new CodeSpec(code), Map.of());
    }

    /**
     * 断言语料被沙箱拒绝
     *
     * @param code 脚本源码
     */
    private static void assertRejected(String code) {
        assertThrows(ScriptSecurityException.class, () -> runVoid(code), "语料未被沙箱拒绝: " + code);
    }

    @Test
    void allowsRecordPatternAndSwitch() {
        //record 与模式匹配 switch 的 indy 引导（ObjectMethods/SwitchBootstraps）须在白名单内
        Object result = runExpr("record Point(int x, int y) { } "
                + "Object p = new Point(1, 2); "
                + "return switch (p) { case Point(int x, int y) -> x + y; default -> -1; };");
        assertEquals(3, result);
    }

    @Test
    void allowsStreamLambdaAndMethodReference() {
        //流式链路与 lambda/方法引用的 indy 引导（LambdaMetafactory）须在白名单内
        Object result = runExpr("return java.util.List.of(\"a\", \"b\").stream()"
                + ".map(java.lang.String::toUpperCase)"
                + ".collect(java.util.stream.Collectors.joining(\"-\"));");
        assertEquals("A-B", result);
    }

    @Test
    void allowsGenericCollections() {
        //泛型签名（Signature 属性）中的类型引用须逐级放行
        Object result = runExpr("java.util.Map<String, java.util.List<Integer>> map = new java.util.HashMap<>(); "
                + "map.put(\"k\", java.util.List.of(1, 2, 3)); "
                + "return map.get(\"k\").size();");
        assertEquals(3, result);
    }

    @Test
    void allowsLocalClassWithTryWithResources() {
        //局部类与 TWR（异常抑制开关）是脚本封装常用形态
        Object result = runExpr("class Res implements AutoCloseable { public void close() { } } "
                + "try (Res r = new Res()) { return \"ok\"; }");
        assertEquals("ok", result);
    }

    @Test
    void allowsRecursiveLocalClass() {
        Object result = runExpr("class Fact { int calc(int n) { return n <= 1 ? 1 : n * calc(n - 1); } } "
                + "return new Fact().calc(5);");
        assertEquals(120, result);
    }

    @Test
    void allowsLocalEnumSwitch() {
        //局部枚举 switch（穷尽分支）的合成映射类须被识别为本编译产物
        Object result = runExpr("enum Color { RED, GREEN } "
                + "Color c = Color.GREEN; "
                + "return switch (c) { case RED -> \"r\"; case GREEN -> \"g\"; };");
        assertEquals("g", result);
    }

    @Test
    void allowsArraysSortAndExceptionCatch() {
        Object sorted = runExpr("int[] arr = {3, 1, 2}; "
                + "java.util.Arrays.sort(arr); "
                + "return java.util.Arrays.toString(arr);");
        assertEquals("[1, 2, 3]", sorted);
        Object message = runExpr("try { throw new IllegalStateException(\"x\"); } "
                + "catch (IllegalStateException e) { return e.getMessage(); }");
        assertEquals("x", message);
    }

    @Test
    void allowsMathDateAndTypeLiteral() {
        //数值/日期格式化是脚本高频能力；Type 通道为描述符闭包（只读类型名）
        Object decimal = runExpr("return new java.math.BigDecimal(\"1.5\")"
                + ".multiply(new java.math.BigDecimal(\"2\")).toPlainString();");
        assertEquals("3.0", decimal);
        Object date = runExpr("return java.time.LocalDateTime.of(2026, 1, 1, 0, 0)"
                + ".format(java.time.format.DateTimeFormatter.ofPattern(\"yyyy-MM-dd\"));");
        assertEquals("2026-01-01", date);
        Object typeName = runExpr("java.lang.reflect.Type t = java.lang.String.class; return t.getTypeName();");
        assertEquals("java.lang.String", typeName);
    }

    @Test
    void allowsPreviouslyDeniedClassReferences() {
        //类引用白名单取消后，以下引用均可通过
        runVoid("java.lang.Class<?> c = java.io.File.class;");
        runVoid("java.util.Timer t = new java.util.Timer();");
        runVoid("java.lang.Thread th = java.lang.Thread.currentThread();");
        runVoid("java.net.URI u = java.net.URI.create(\"https://example.com\");");
        runVoid("class Holder extends java.util.ArrayList<java.io.File> { } int x = 1;");
    }

    @Test
    void stillRejectsSystemExit() {
        assertRejected("java.lang.System.exit(0);");
    }

    @Test
    void stillRejectsReflectionVectors() {
        assertRejected("java.lang.Class<?> c = java.lang.Class.forName(\"java.lang.String\");");
        assertRejected("Object o = \"x\"; o.getClass().getSimpleName();");
    }

    @Test
    void rejectsParallelStreamVectors() {
        //parallelStream 按静态类型分发（owner 为 List/Set/Collection 等），须按方法名+描述符整体封禁
        assertRejected("java.util.List<String> list = java.util.List.of(\"a\"); list.parallelStream();");
        assertRejected("java.util.Arrays.parallelSort(new int[]{3, 1, 2});");
    }

    @Test
    void evaluatorSurvivesRejection() {
        //毒化回归防护：被拒编译的产物残留在类加载器字节码表中，不得影响后续编译
        assertRejected("java.lang.System.exit(0);");
        assertEquals("ok", runExpr("return \"ok\";"));
    }
}
