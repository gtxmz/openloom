package com.openloom.core.arch;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 源文件规模门禁：四巨类 Facade ≤800 行，其余源文件 ≤1000 行。
 * <p>阶段 2 不拆的存量巨类进白名单并锁定当前行数（只许减小不许增长）；
 * 白名单按「模块内路径」匹配（/src/main/java/ 之后的部分），M6 模块搬迁不影响。</p>
 */
class SizeGuardTest {

    /** 四巨类门面行数上限 */
    private static final int FACADE_MAX_LINES = 800;
    /** 普通源文件行数上限 */
    private static final int CLASS_MAX_LINES = 1000;

    /** 四个 Facade（阶段 2 已按职责拆出协作类，门面保持在该上限内） */
    private static final List<String> FACADES = List.of(
            "com/openloom/core/service/impl/bizData/BizDataService.java",
            "com/openloom/core/service/impl/bizDesign/BizDesignService.java",
            "com/openloom/core/service/impl/flow/FlowEngineService.java",
            "com/openloom/core/service/impl/schema/DynamicTableFacade.java");

    /** 阶段 2 范围外的存量巨类：锁定当前行数，只许减小 */
    private static final Map<String, Integer> LEGACY_OVERSIZE = legacyOversize();

    private static Map<String, Integer> legacyOversize() {
        var map = new LinkedHashMap<String, Integer>();
        map.put("com/openloom/core/service/impl/bizQuery/BizQueryService.java", 3107);
        map.put("com/openloom/core/service/impl/configSync/ConfigSyncTargetService.java", 2593);
        map.put("com/openloom/core/service/impl/log/LogService.java", 2311);
        map.put("com/openloom/core/service/impl/flow/FlowQueryService.java", 2252);
        map.put("com/openloom/core/service/impl/user/UserService.java", 1806);
        map.put("com/openloom/core/service/impl/auth/AuthService.java", 1640);
        map.put("com/openloom/core/service/impl/dataflow/DataFlowRunService.java", 1501);
        map.put("com/openloom/core/service/impl/http/HttpSupport.java", 1481);
        map.put("com/openloom/core/service/impl/dyapi/DynamicApiService.java", 1479);
        map.put("com/openloom/core/service/impl/perm/PermService.java", 1399);
        map.put("com/openloom/core/service/impl/ai/AiChatService.java", 1342);
        map.put("com/openloom/core/service/impl/ai/AiVectorIndexService.java", 1222);
        map.put("com/openloom/core/service/impl/bizCalc/BizCalcService.java", 1209);
        map.put("com/openloom/core/excel/read/ExcelReader.java", 1202);
        map.put("com/openloom/core/query/QueryScriptExecutor.java", 1142);
        map.put("com/openloom/core/service/impl/dataflow/DataFlowRunRecorder.java", 1091);
        map.put("com/openloom/core/service/impl/flow/FlowTokenService.java", 1080);
        map.put("com/openloom/core/service/impl/dyapi/DyApiTableExecutor.java", 1037);
        map.put("com/openloom/core/service/impl/auth/AuthSupport.java", 1034);
        map.put("com/openloom/core/service/impl/bizData/BizDataQueryService.java", 1013);
        map.put("com/openloom/core/service/impl/notice/NoticeService.java", 1008);
        return map;
    }

    @Test
    void facadesStayWithinBudget() {
        var lines = scanSources();
        for (var facade : FACADES) {
            var count = lines.get(facade);
            if (count == null) {
                fail("Facade 源文件不存在：" + facade);
            }
            assertTrue(count <= FACADE_MAX_LINES,
                    () -> "Facade 超过 " + FACADE_MAX_LINES + " 行：" + facade + " = " + count);
        }
    }

    @Test
    void nonLegacySourcesStayWithinBudget() {
        var lines = scanSources();
        var violations = new StringBuilder();
        for (var entry : lines.entrySet()) {
            var file = entry.getKey();
            var count = entry.getValue();
            var legacyLimit = LEGACY_OVERSIZE.get(file);
            if (legacyLimit != null) {
                if (count > legacyLimit) {
                    violations.append(file).append(" 白名单锁定 ").append(legacyLimit)
                            .append(" 行，实际 ").append(count).append('\n');
                }
            } else if (count > CLASS_MAX_LINES) {
                violations.append(file).append(" 超过 ").append(CLASS_MAX_LINES)
                        .append(" 行，实际 ").append(count).append('\n');
            }
        }
        assertTrue(violations.isEmpty(), () -> "发现超限源文件：\n" + violations);
    }

    @Test
    void legacyWhitelistFilesExist() {
        var lines = scanSources();
        var missing = LEGACY_OVERSIZE.keySet().stream().filter(key -> !lines.containsKey(key)).toList();
        assertTrue(missing.isEmpty(), () -> "白名单文件不存在（路径需随拆分/搬迁同步更新）：" + missing);
        for (var facade : FACADES) {
            assertFalse(LEGACY_OVERSIZE.containsKey(facade), "Facade 不得进存量白名单：" + facade);
        }
    }

    /**
     * 扫描 core 家族全部模块的 main 源文件 → 行数（key 为 /src/main/java/ 之后的模块内路径）。
     */
    private static Map<String, Integer> scanSources() {
        var root = repoRoot();
        var result = new LinkedHashMap<String, Integer>();
        try (var modules = Files.list(root)) {
            var sources = modules.filter(Files::isDirectory)
                    .filter(dir -> dir.getFileName().toString().startsWith("core"))
                    .map(dir -> dir.resolve("src/main/java"))
                    .filter(Files::isDirectory)
                    .flatMap(SizeGuardTest::walkJavaFiles)
                    .toList();
            for (var file : sources) {
                result.put(sourceKey(root, file), countLines(file));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("扫描源文件失败", e);
        }
        return result;
    }

    private static Stream<Path> walkJavaFiles(Path dir) {
        try {
            return Files.walk(dir).filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".java"));
        } catch (IOException e) {
            throw new UncheckedIOException("遍历目录失败：" + dir, e);
        }
    }

    private static String sourceKey(Path root, Path file) {
        var rel = root.relativize(file).toString().replace('\\', '/');
        var marker = "/src/main/java/";
        var index = rel.indexOf(marker);
        if (index < 0) {
            throw new IllegalStateException("无法识别的源文件路径：" + rel);
        }
        return rel.substring(index + marker.length());
    }

    private static int countLines(Path file) {
        try (var lines = Files.lines(file)) {
            return (int) lines.count();
        } catch (IOException e) {
            throw new UncheckedIOException("读取文件失败：" + file, e);
        }
    }

    private static Path repoRoot() {
        var dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("core/src/main/java"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("无法从工作目录定位仓库根（应含 core/src/main/java）");
        }
        return dir;
    }
}
