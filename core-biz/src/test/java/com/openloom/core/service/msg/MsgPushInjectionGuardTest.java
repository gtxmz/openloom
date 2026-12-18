package com.openloom.core.service.msg;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息推送注入门禁：禁止以 {@code @Inject IMsgPushService} 按类型直接注入。
 * <p>Solon 按类型解析走 beanWrapsOfType 的“先注册者胜出”，存在多个厂商实现（workwx/dingtalk 等）时
 * 不会报错而是静默注入注册顺序靠前的一个，结果不可控；统一通过 MsgPushServiceManager 的
 * getDefault()/get(provider) 获取实现。批量收集（Map/List 注入）与实现类本身不受限。</p>
 */
class MsgPushInjectionGuardTest {

    private static final Pattern DIRECT_TYPE = Pattern.compile(
            "(?:^|[\\s(,])(?:[A-Za-z0-9_.]+\\.)?IMsgPushService\\s+[A-Za-z_]");

    @Test
    void noDirectInjectOfMsgPushService() throws IOException {
        var dir = repoRoot().resolve("core-biz/src/main/java");
        assertTrue(Files.isDirectory(dir), "找不到 core-biz 源码目录: " + dir.toAbsolutePath());
        var violations = new ArrayList<String>();
        try (var paths = Files.walk(dir)) {
            for (var file : paths.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                var lines = Files.readAllLines(file);
                var rel = repoRoot().relativize(file);
                for (int i = 0; i < lines.size(); i++) {
                    var line = lines.get(i);
                    if (isDirectInject(lines, i)) {
                        violations.add(rel + ":" + (i + 1) + " → " + line.trim());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "以下位置直接 @Inject IMsgPushService，多厂商实现并存时 Solon 会静默注入先注册的一个，"
                        + "请改为经 MsgPushServiceManager.getDefault()/get(provider) 获取：\n"
                        + String.join("\n", violations));
    }

    private static boolean isDirectInject(java.util.List<String> lines, int idx) {
        var line = lines.get(idx).trim();
        if (line.startsWith("*") || line.startsWith("//")) {
            return false;
        }
        if (line.startsWith("@Inject")) {
            var rest = stripAnnotations(line);
            if (!rest.isEmpty()) {
                return DIRECT_TYPE.matcher(rest).find();
            }
            for (int j = idx + 1; j < lines.size(); j++) {
                var next = lines.get(j).trim();
                if (next.isEmpty() || next.startsWith("@") || next.startsWith("//") || next.startsWith("*")) {
                    continue;
                }
                return DIRECT_TYPE.matcher(next).find();
            }
            return false;
        }
        return false;
    }

    private static String stripAnnotations(String line) {
        var rest = line;
        while (rest.startsWith("@")) {
            int end = annotationEnd(rest);
            if (end < 0) {
                return "";
            }
            rest = rest.substring(end).trim();
        }
        return rest;
    }

    private static int annotationEnd(String s) {
        int i = 1;
        while (i < s.length() && (Character.isJavaIdentifierPart(s.charAt(i)) || s.charAt(i) == '.')) {
            i++;
        }
        if (i < s.length() && s.charAt(i) == '(') {
            int depth = 0;
            for (; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        return i + 1;
                    }
                }
            }
            return -1;
        }
        return i;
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
}
