package com.openloom.common.domain.ai;

import lombok.Data;

import java.util.Map;

/**
 * 对话请求的工具定义（OpenAI兼容协议的tools数组元素）
 */
@Data
public class ToolDef {
    /**
     * 工具类型，固定为function
     */
    private String type = "function";
    /**
     * 函数定义
     */
    private ToolFunction function;

    /**
     * 构建函数型工具定义
     *
     * @param name        工具名
     * @param description 工具说明
     * @param parameters  入参JSON Schema
     * @return 工具定义
     */
    public static ToolDef of(String name, String description, Map<String, Object> parameters) {
        var function = new ToolFunction();
        function.setName(name);
        function.setDescription(description);
        function.setParameters(parameters);
        var def = new ToolDef();
        def.setFunction(function);
        return def;
    }

    /**
     * 函数定义
     */
    @Data
    public static class ToolFunction {
        /**
         * 工具名（模型回传tool_calls时按该名称引用）
         */
        private String name;
        /**
         * 工具说明（供模型判断何时调用）
         */
        private String description;
        /**
         * 入参JSON Schema（type=object，含properties/required）
         */
        private Map<String, Object> parameters;
    }
}