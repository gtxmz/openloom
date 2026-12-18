package com.openloom.common.jsonpath.function;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPath;
import com.openloom.common.jsonpath.JsonPathException;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.QueryResult;
import com.openloom.common.jsonpath.util.ExprUtil;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 函数调用：解析形如 `count(@.tags)`、`concat('a')` 的描述并求值。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class FunctionCall {
    private final String funcName;
    private final Function func;
    private final List<Object> args;

    public FunctionCall(String description) {
        int bl = description.indexOf('(');

        this.funcName = description.substring(0, bl);
        String argsStr = description.substring(bl + 1, description.length() - 1);
        List<String> chunks = ExprUtil.splitSelectors(argsStr);

        this.func = FunctionRegistry.get(funcName);
        if (func == null) {
            throw new JsonPathException("The function not found: " + funcName);
        }

        this.args = new ArrayList<>(chunks.size());

        for (String arg : chunks) {
            if (!arg.isEmpty()) {
                char ch = arg.charAt(0);
                if (ch == '@' || ch == '$') {
                    args.add(JsonPath.parse(arg));
                } else if (ch == '/') {
                    args.add(JsonNodes.textNode(arg));
                } else {
                    args.add(JsonNodes.literal(arg));
                }
            }
        }
    }

    @Override
    public String toString() {
        return funcName;
    }

    /**
     * 段形式求值：首个参数为当前节点列表的包装。
     */
    public JsonNode apply(QueryContext ctx, List<JsonNode> currentNodes) {
        List<JsonNode> argNodes = new ArrayList<>(args.size() + 1);
        argNodes.add(JsonNodes.arrayOf(currentNodes));

        for (Object arg : args) {
            argNodes.add((JsonNode) arg);
        }

        return func.apply(ctx, argNodes);
    }

    /**
     * 操作元形式求值：参数为嵌套路径/字面量，无当前节点包装。
     */
    public JsonNode apply(QueryContext ctx, JsonNode node) {
        List<JsonNode> argNodes = new ArrayList<>(args.size());

        QueryContext queryContext = null;

        for (Object arg : args) {
            if (arg instanceof JsonPath jsonPath) {
                QueryResult result = ctx.nestedQuery(node, jsonPath);
                if (queryContext == null) {
                    queryContext = result.getContext();
                }
                argNodes.add(JsonNodes.arrayOf(result.getNodes()));
            } else {
                argNodes.add((JsonNode) arg);
            }
        }

        return func.apply(queryContext == null ? ctx : queryContext, argNodes);
    }
}