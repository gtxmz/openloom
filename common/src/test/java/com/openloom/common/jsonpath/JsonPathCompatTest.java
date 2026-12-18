package com.openloom.common.jsonpath;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自建 JSONPath 引擎与 snack4 golden 基线逐条比对。
 */
public class JsonPathCompatTest {

    private static final String GOLDEN = "/jsonpath-golden/golden.json";

    @Test
    void compatWithSnack4Golden() throws Exception {
        JsonNode cases;
        try (InputStream in = getClass().getResourceAsStream(GOLDEN)) {
            assertTrue(in != null, "缺少 golden 资源 " + GOLDEN + "，请先运行 JsonPathGoldenGeneratorTest 并复制产物");
            cases = JsonNodes.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertTrue(cases.size() >= 300, "golden 用例数不足 300，实际 " + cases.size());

        List<String> failures = new ArrayList<>();
        int passed = 0;
        for (JsonNode c : cases) {
            String docKey = c.get("doc").stringValue();
            String path = c.get("path").stringValue();
            boolean expectError = c.get("error").asBoolean();
            String expect = c.get("result").isNull() ? null : c.get("result").stringValue();

            String actual;
            boolean actualError = false;
            try {
                actual = JsonNodes.toJson(JsonPaths.select(JsonPathCases.DOCS.get(docKey), path));
            } catch (Throwable e) {
                actualError = true;
                actual = e.getClass().getName();
            }

            if (expectError) {
                if (!actualError) {
                    failures.add(docKey + " :: " + path + "\n  期望抛异常，实际返回 " + actual);
                } else {
                    passed++;
                }
                continue;
            }
            if (actualError) {
                failures.add(docKey + " :: " + path + "\n  期望 " + expect + "\n  实际抛异常 " + actual);
            } else if (!sameJson(expect, actual)) {
                failures.add(docKey + " :: " + path + "\n  期望 " + expect + "\n  实际 " + actual);
            } else {
                passed++;
            }
        }

        System.out.println("jsonpath compat: passed=" + passed + ", failed=" + failures.size() + ", total=" + cases.size());
        assertTrue(failures.isEmpty(), "共 " + failures.size() + " 条不一致:\n" + String.join("\n", failures));
        assertEquals(cases.size(), passed);
    }

    private static boolean sameJson(String expect, String actual) {
        if (expect == null || actual == null) {
            return expect == null && actual == null;
        }
        if (expect.equals(actual)) {
            return true;
        }
        try {
            return JsonNodes.parse(expect).equals(JsonNodes.parse(actual));
        } catch (Exception e) {
            return false;
        }
    }
}