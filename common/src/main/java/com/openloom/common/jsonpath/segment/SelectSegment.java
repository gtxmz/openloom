package com.openloom.common.jsonpath.segment;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.selector.FilterSelector;
import com.openloom.common.jsonpath.selector.IndexSelector;
import com.openloom.common.jsonpath.selector.NameSelector;
import com.openloom.common.jsonpath.selector.QuerySelector;
import com.openloom.common.jsonpath.selector.Selector;
import com.openloom.common.jsonpath.selector.SliceSelector;
import com.openloom.common.jsonpath.selector.WildcardSelector;
import com.openloom.common.jsonpath.util.ExprUtil;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 方括号选择段：解析 `[...]` 内的多个选择器并依次求值。
 *
 * <p>选择器分派：`*` → 通配；`$`/`@` → 动态查询；`?` → 过滤；引号 → 名称；
 * 含 `:` → 切片；数字 → 下标；其余 → 名称。</p>
 *
 */
public class SelectSegment extends AbstractSegment {
    private final String description;
    private final List<Selector> selectors;
    private boolean multiple;
    private boolean expanded;

    public SelectSegment(String description) {
        List<String> chunks = ExprUtil.splitSelectors(description);

        this.description = description;
        this.selectors = new ArrayList<>(chunks.size());

        for (String chunk : chunks) {
            if (chunk.isEmpty()) {
                continue;
            }

            Selector selector;
            char ch = chunk.charAt(0);

            if (ch == '*') {
                selector = WildcardSelector.getInstance();
            } else if (ch == '$' || ch == '@') {
                selector = new QuerySelector(chunk);
            } else if (ch == '?') {
                selector = new FilterSelector(chunk);
            } else if (ch == '\'') {
                selector = new NameSelector(chunk);
            } else if (chunk.indexOf(':') >= 0) {
                selector = new SliceSelector(chunk);
            } else if (JsonNodes.isNumberLiteral(chunk)) {
                selector = new IndexSelector(chunk);
            } else {
                selector = new NameSelector(chunk);
            }

            multiple = multiple || selector.isMultiple();
            expanded = expanded || selector.isExpanded();
            selectors.add(selector);
        }
    }

    @Override
    public String toString() {
        return "[" + description + "]";
    }

    @Override
    public boolean isMultiple() {
        return multiple;
    }

    @Override
    public boolean isExpanded() {
        return expanded;
    }

    @Override
    public List<JsonNode> resolve(QueryContext ctx, List<JsonNode> currentNodes) {
        List<JsonNode> result = new ArrayList<>(Math.min(8, currentNodes.size()));

        for (Selector selector : selectors) {
            selector.select(ctx, isDescendant(), currentNodes, result::add);
        }

        return result;
    }
}