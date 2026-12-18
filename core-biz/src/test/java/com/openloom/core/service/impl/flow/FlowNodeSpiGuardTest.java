package com.openloom.core.service.impl.flow;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作流节点 SPI 门禁：引擎与内置节点实现中不得再按节点类型做分支。
 * <p>类型标识本身（handler 的 {@code return FlowConst.TYPE_XXX;}、注册表的内置清单）允许出现；
 * 禁止的是把 {@code TYPE_*} 当作条件——{@code equals} 比较、{@code switch} 分派、{@code case} 标签。
 * 新增节点能力必须落在 handler 实现上（advance/probe/editableFields/refs 等），而不是回到引擎里加 if。</p>
 */
class FlowNodeSpiGuardTest {

    @Test
    void enginePackageHasNoTypeBasedBranching() throws IOException {
        var dir = repoRoot().resolve("core-biz/src/main/java/com/openloom/core/service/impl/flow");
        assertTrue(Files.isDirectory(dir), "找不到工作流实现目录: " + dir.toAbsolutePath());
        var violations = new ArrayList<String>();
        try (var paths = Files.list(dir)) {
            for (var file : paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                var lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    var line = lines.get(i);
                    if (isTypeBranching(line)) {
                        violations.add(file.getFileName() + ":" + (i + 1) + " → " + line.trim());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "以下位置仍按节点类型做分支，应改为 registry().get(type) 的能力调用或注册表静态判定：\n"
                        + String.join("\n", violations));
    }

    private static Path repoRoot() {
        var dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("core-biz/src/main/java"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("无法从工作目录定位仓库根（应含 core-biz/src/main/java）");
        }
        return dir;
    }

    private static boolean isTypeBranching(String line) {
        if (!line.contains("FlowConst.TYPE_")) {
            return false;
        }
        return line.contains(".equals")
                || line.trim().startsWith("case FlowConst.TYPE_")
                || (line.contains("switch") && line.contains("getType()"));
    }
}
