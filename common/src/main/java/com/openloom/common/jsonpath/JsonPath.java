package com.openloom.common.jsonpath;

import com.openloom.common.jsonpath.segment.Segment;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析后的 JSONPath 表达式，按路径字符串缓存（LRU 512）。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class JsonPath {
    private static final Map<String, JsonPath> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(512, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, JsonPath> eldest) {
                    return size() > 512;
                }
            });

    /**
     * 解析路径（必须以 `$` 或 `@` 开头），结果按表达式缓存。
     */
    public static JsonPath parse(String path) {
        if (!path.startsWith("$") && !path.startsWith("@")) {
            throw new JsonPathException("Path must start with $");
        }

        return CACHE.computeIfAbsent(path, JsonPathParser::parse);
    }

    @Getter
    private final String expression;
    private final List<Segment> segments;
    @Getter
    private final boolean rooted;

    public JsonPath(String expression, List<Segment> segments) {
        this.expression = expression;
        this.segments = segments;
        this.rooted = expression.charAt(0) == '$';
    }

    public List<Segment> getSegments() {
        return Collections.unmodifiableList(segments);
    }

    /**
     * 执行查询。
     */
    public QueryResult select(JsonNode root) {
        QueryContext ctx = new QueryContext(root);

        List<JsonNode> currentNodes = Collections.singletonList(root);

        for (Segment seg : segments) {
            currentNodes = seg.resolve(ctx, currentNodes);
            ctx.tailafter(seg);
        }

        return new QueryResult(ctx, currentNodes);
    }

    @Override
    public String toString() {
        return "JsonPath{" + "path='" + expression + '\'' + ", segments=" + segments + '}';
    }
}