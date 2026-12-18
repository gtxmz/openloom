package com.openloom.core.script.analysis;

import com.openloom.core.script.dto.ScriptAnalyzeDTO;
import com.openloom.core.script.dto.ScriptAnalyzeResultDTO;
import com.openloom.core.script.dto.ScriptCompletionDTO;
import com.openloom.core.script.dto.ScriptDiagnosticDTO;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.impl.script.ScriptAnalysisService;
import org.junit.jupiter.api.Test;
import org.noear.liquor.eval.CodeSpec;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本静态分析器测试：钉住位置映射、与 liquor 的编译结论一致性、真实符号补全与不执行特性。
 */
class ScriptAnalyzerTest {
    /**
     * 构造业务脚本的代码声明（声明集单一事实源）
     *
     * @param code 脚本内容
     * @return 代码声明
     */
    private static CodeSpec biz(String code) {
        return BizScriptExecutor.buildScriptCodeSpec(code);
    }

    /**
     * 取第一条错误诊断
     *
     * @param result 分析结果
     * @return 错误诊断
     */
    private static ScriptDiagnosticDTO firstError(ScriptAnalyzeResultDTO result) {
        return result.getDiagnostics().stream()
                .filter(d -> "ERROR".equals(d.getSeverity()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未产生错误诊断"));
    }

    @Test
    void mapsDiagnosticToUserLineAndColumn() {
        var result = ScriptAnalyzer.analyze(biz("int a = 1;\nint b = notDefined;\n"), null, null, false);
        var error = firstError(result);
        assertEquals(2, error.getStartLine());
        assertEquals(9, error.getStartColumn());
        assertTrue(error.getEndColumn() > error.getStartColumn());
    }

    @Test
    void keepsUserLineNumbersWhenExtractingImports() {
        CodeSpec spec = biz("import java.util.List;\nint a = 1;\nint b = notDefined;\n");
        ComposedSource composed = SourceComposer.compose(spec);
        assertEquals(1, composed.toUserLine(4));
        assertEquals(3, composed.toUserLine(composed.getUserStartLine() + 2));
        assertEquals(3, firstError(ScriptAnalyzer.analyze(spec, null, null, false)).getStartLine());
    }

    @Test
    void mapsCoordinatesWithCrlfAndUnicode() {
        String code = "String s = \"中文\";\r\nif (true) {\r\n\tint x = notDefined;\r\n}\r\n";
        var error = firstError(ScriptAnalyzer.analyze(biz(code), null, null, false));
        assertEquals(3, error.getStartLine());
        assertEquals(10, error.getStartColumn());
    }

    @Test
    void composesExpressionModeWithReturnPrefix() {
        CodeSpec spec = new CodeSpec("businessId + 1").returnType(Object.class);
        ComposedSource composed = SourceComposer.compose(spec);
        assertTrue(composed.getSource().contains("return businessId + 1;\n"));
        assertEquals(8, composed.toWrappedColumn(1, 1));
    }

    @Test
    void agreesWithLiquorOnCompilationResult() {
        List<String> samples = List.of(
                "data.put(\"x\", 1);",
                "log.info(\"value={}\", data.get(\"x\"));",
                "if (businessId != null) { data.put(\"id\", businessId); }",
                "int b = notDefined;",
                "String s = String.valueOf(data.get(\"x\"));",
                "Long copy = businessId;",
                "Long model = modelId;",
                "Long row = dataId;",
                "Long instance = instanceId;",
                "String node = nodeId;",
                "boolean hasDb = db != null;",
                "String name = flowScriptAssistant.getUserName(businessId);");
        for (String code : samples) {
            boolean liquorOk = canCompileWithLiquor(code);
            boolean analyzerOk = ScriptAnalyzer.analyze(biz(code), null, null, false).getDiagnostics().stream()
                    .noneMatch(d -> "ERROR".equals(d.getSeverity()));
            assertEquals(liquorOk, analyzerOk, "编译结论不一致: " + code);
        }
    }

    @Test
    void completesInjectedVariables() {
        var result = ScriptAnalyzer.analyze(biz("da"), 1, 3, true);
        assertTrue(result.getCompletions().stream()
                        .anyMatch(c -> "data".equals(c.getLabel()) && "variable".equals(c.getKind())),
                "补全应包含注入变量 data: " + result.getCompletions().size() + " 项");
    }

    @Test
    void completesAllInjectedVariables() {
        Map<String, String> cases = Map.of(
                "bu", "businessId",
                "mo", "modelId",
                "dataI", "dataId",
                "in", "instanceId",
                "no", "nodeId",
                "da", "data",
                "db", "db",
                "lo", "log",
                "fl", "flowScriptAssistant");
        cases.forEach((prefix, expected) -> {
            var result = ScriptAnalyzer.analyze(biz(prefix), 1, prefix.length() + 1, true);
            assertTrue(result.getCompletions().stream().anyMatch(c -> expected.equals(c.getLabel())),
                    prefix + " 应补全出 " + expected + "，实际 " + result.getCompletions().size() + " 项");
        });
    }

    @Test
    void completesMembersOfInjectedMap() {
        var result = ScriptAnalyzer.analyze(biz("data."), 1, 6, true);
        assertTrue(result.getCompletions().stream()
                        .anyMatch(c -> "get".equals(c.getLabel()) && "method".equals(c.getKind())),
                "补全应包含 Map.get: " + result.getCompletions().size() + " 项");
    }

    @Test
    void completesMembersOfPlatformInjectedType() {
        var result = ScriptAnalyzer.analyze(biz("flowScriptAssistant."), 1, 21, true);
        assertTrue(result.getCompletions().stream()
                        .anyMatch(c -> "getUserName".equals(c.getLabel()) && "method".equals(c.getKind())),
                "补全应包含平台类型方法 getUserName: " + result.getCompletions().size() + " 项");
    }

    @Test
    void completesMemberPrefixAfterTyping() {
        var result = ScriptAnalyzer.analyze(biz("data.ge"), 1, 8, true);
        assertTrue(result.getCompletions().stream()
                        .anyMatch(c -> "get".equals(c.getLabel()) && "method".equals(c.getKind())),
                "输入成员名前缀后应仍按成员补全: " + result.getCompletions().size() + " 项");
    }

    @Test
    void doesNotExecuteUserCode() {
        System.clearProperty("open-loom.analysis.side");
        ScriptAnalyzer.analyze(biz("System.setProperty(\"open-loom.analysis.side\", \"1\");"), null, null, false);
        assertNull(System.getProperty("open-loom.analysis.side"));
    }

    @Test
    void degradesWithoutThrowingForOversizeAndEmptyContent() {
        ScriptAnalysisService service = new ScriptAnalysisService();
        service.init();

        ScriptAnalyzeDTO oversize = new ScriptAnalyzeDTO();
        oversize.setScene(ScriptAnalysisProfiles.BIZ);
        oversize.setContent("x".repeat(70 * 1024));
        assertEquals("TOO_LARGE", service.analyze(oversize).getDegraded());

        ScriptAnalyzeDTO unknown = new ScriptAnalyzeDTO();
        unknown.setScene("NOT_EXISTS");
        unknown.setContent("int a = 1;");
        assertEquals("UNSUPPORTED", service.analyze(unknown).getDegraded());
    }

    @Test
    void reusesFileManagerWithoutStateLeak() {
        ScriptAnalyzeResultDTO first = ScriptAnalyzer.analyze(biz("data.ge"), 1, 8, true);
        ScriptAnalyzeResultDTO second = ScriptAnalyzer.analyze(biz("data.ge"), 1, 8, true);
        List<String> firstLabels = first.getCompletions().stream().map(ScriptCompletionDTO::getLabel).toList();
        List<String> secondLabels = second.getCompletions().stream().map(ScriptCompletionDTO::getLabel).toList();
        assertFalse(firstLabels.isEmpty(), "首次分析应给出成员候选");
        assertEquals(firstLabels, secondLabels, "文件管理器复用后候选应完全一致");
        assertEquals(first.getDiagnostics().size(), second.getDiagnostics().size(), "诊断数量应一致");
    }

    @Test
    void analysisIsFastEnough() {
        ScriptAnalyzer.analyze(biz("data.put(\"x\", 1);"), null, null, false);
        long start = System.nanoTime();
        ScriptAnalyzer.analyze(biz("data.put(\"x\", 1);"), null, null, false);
        long costMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(costMs < 5000, "单次分析耗时 " + costMs + "ms");
    }

    /**
     * 用 liquor 编译脚本（只编译不执行），判断是否可编译
     *
     * @param code 脚本内容
     * @return 是否编译通过
     */
    private static boolean canCompileWithLiquor(String code) {
        try {
            OpenloomScripts.compile(biz(code));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
