package com.openloom.core.kernel;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内核层边界约束：{@code com.openloom.core.kernel} 只承载平台通用能力，不得反向依赖业务域。
 *
 * <p>约束口径：
 * <ul>
 *     <li>禁止 import {@code com.openloom.core.domain.*}（业务域实体与 DTO）；</li>
 *     <li>禁止 import {@code com.openloom.core.service.*} 与 {@code com.openloom.core.controller.*}（上层实现）；</li>
 *     <li>允许依赖 {@code com.openloom.common.*}、{@code com.openloom.core.utils}、{@code com.openloom.core.annotation}、
 *     {@code com.openloom.core.constant} 等无关业务语义的基础设施。</li>
 * </ul>
 *
 * <p>白名单仅 {@link #ALLOWED_DOMAIN_IMPORTS} 中精确列举的条目，新增条目必须在注释中写明理由。
 */
@DisplayName("内核层边界约束")
class KernelBoundaryTest {

    /**
     * 内核包源码相对路径（相对仓库根下的 core-model 模块）。
     */
    private static final String KERNEL_SOURCE_PATH = "src/main/java/com/openloom/core/kernel";

    /**
     * 禁止的内核外向包前缀。
     */
    private static final List<String> FORBIDDEN_PREFIXES = List.of(
            "com.openloom.core.domain.",
            "com.openloom.core.service.",
            "com.openloom.core.controller."
    );

    /**
     * 白名单：内核实体基类与租户实体的导航关联。
     * CompEntity 上的 {@code @Navigate company} 是租户维度的内核级关联，短期内无法解耦，
     * 故仅放行该实体本身，不扩展为整个 company 域。
     */
    private static final Set<String> ALLOWED_DOMAIN_IMPORTS = Set.of(
            "com.openloom.core.domain.company.SysCompEntity"
    );

    @Test
    @DisplayName("kernel 包不得 import 业务域、service 与 controller")
    void kernelMustNotDependOnBusinessLayers() throws Exception {
        Path kernelDir = resolveKernelDir();
        List<String> violations = new ArrayList<>();

        try (Stream<Path> files = Files.walk(kernelDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i).strip();
                    String reference = extractReference(line);
                    if (reference == null) {
                        continue;
                    }
                    if (ALLOWED_DOMAIN_IMPORTS.contains(reference)) {
                        continue;
                    }
                    for (String prefix : FORBIDDEN_PREFIXES) {
                        if (reference.startsWith(prefix)) {
                            violations.add(kernelDir.relativize(file) + ":" + (i + 1) + " -> " + reference);
                            break;
                        }
                    }
                }
            }
        }

        assertTrue(violations.isEmpty(),
                () -> "内核层出现反向依赖，请下沉公共契约或把该类移出 kernel：\n" + String.join("\n", violations));
    }

    /**
     * 从一行源码中提取对外类型的引用（import 或正文内联全限定名）。
     *
     * @param line 已去除首尾空白的源码行
     * @return 引用到的全限定类名，非引用行返回 {@code null}
     */
    private static String extractReference(String line) {
        if (line.startsWith("import ")) {
            String reference = line.substring("import ".length());
            if (reference.startsWith("static ")) {
                reference = reference.substring("static ".length());
            }
            int end = reference.indexOf(';');
            return end > 0 ? reference.substring(0, end) : reference;
        }
        // 跳过注释，避免 javadoc 中的说明性提及误判
        if (line.startsWith("*") || line.startsWith("//") || line.startsWith("/*")) {
            return null;
        }
        if (line.contains("com.openloom.core.domain.")) {
            int start = line.indexOf("com.openloom.core.domain.");
            int end = start;
            while (end < line.length() && (Character.isLetterOrDigit(line.charAt(end)) || line.charAt(end) == '.')) {
                end++;
            }
            return line.substring(start, end);
        }
        return null;
    }

    /**
     * 定位内核包源码目录：从当前工作目录向上找到含 core-model 模块的仓库根。
     *
     * @return 内核包源码目录
     */
    private static Path resolveKernelDir() {
        Path cwd = Paths.get("").toAbsolutePath();
        for (Path p = cwd; p != null; p = p.getParent()) {
            Path candidate = p.resolve("core-model").resolve(KERNEL_SOURCE_PATH);
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("未找到内核包源码目录，期望 <repo>/core-model/" + KERNEL_SOURCE_PATH
                + "，当前工作目录 " + cwd);
    }
}
