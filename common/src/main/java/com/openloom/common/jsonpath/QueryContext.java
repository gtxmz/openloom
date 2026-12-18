package com.openloom.common.jsonpath;

import com.openloom.common.jsonpath.segment.DescendantSegment;
import com.openloom.common.jsonpath.segment.FunctionSegment;
import com.openloom.common.jsonpath.segment.Segment;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Map;

/**
 * 查询上下文：跟踪"多值/展开/后代"状态，承载根节点与嵌套查询缓存。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class QueryContext {
    @Getter
    private final JsonNode root;

    @Getter
    private boolean multiple;
    @Getter
    private boolean expanded;
    @Getter
    private boolean descendant;

    private Map<String, QueryResult> attach;

    public QueryContext(JsonNode root) {
        this.root = root;
    }

    /**
     * 执行某段之后的状态跟踪。
     */
    public void tailafter(Segment seg) {
        if (seg instanceof DescendantSegment) {
            descendant = true;
        }

        if (seg instanceof FunctionSegment) {
            multiple = false;
        } else {
            multiple = multiple || seg.isMultiple();
        }

        expanded = expanded || seg.isExpanded();
    }

    /**
     * 内嵌查询（`@.user.name`）。
     *
     * <p>根路径（`$` 开头）结果按表达式缓存；相对路径对目标节点求值。</p>
     */
    public QueryResult nestedQuery(JsonNode target, JsonPath query) {
        if (query.isRooted()) {
            if (attach == null) {
                attach = new HashMap<>();
            }
            return attach.computeIfAbsent(query.getExpression(), _ -> query.select(root));
        }

        return query.select(target);
    }
}