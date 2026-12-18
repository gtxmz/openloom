package com.openloom.core.service.impl.mcp;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiParam;
import com.openloom.core.domain.dyapi.DyApiParamLocationEnum;
import com.openloom.core.domain.dyapi.DyApiParamTypeEnum;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import lombok.extern.slf4j.XSlf4j;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * MCP 工具参数桥：tools/call 的 arguments 对象 → 动态接口执行器所需的 query / body / header。
 * <p>执行语义不复制：三类型仍走 {@code DynamicApiService.invoke}，本类只负责形状转换与前置校验
 * （必填 / 类型 / 枚举），失败抛 {@link ArgumentException}（协议层转 -32602）</p>
 */
@XSlf4j
public final class McpArgumentBridge {

    private McpArgumentBridge() {
    }

    /**
     * 转换后的执行入参
     *
     * @param query  查询参数（每键首值，已字符串化）
     * @param body   请求体原文（JSON，可为空）
     * @param header 请求头（每键首值）
     */
    public record ExecutionArgs(Map<String, String> query, String body, Map<String, String> header) {
    }

    /**
     * 前置校验：必填、类型与枚举（值缺失且非必填时跳过）
     *
     * @param params 入参定义，可为空
     * @param args   工具参数
     * @throws ArgumentException 校验不通过时抛出
     */
    public static void validate(List<DyApiParam> params, Map<String, Object> args) {
        if (params == null || params.isEmpty()) {
            return;
        }
        for (var param : params) {
            if (param == null || StringUtils.isEmpty(param.getName())) {
                continue;
            }
            var name = param.getName();
            var value = args == null ? null : args.get(name);
            if (value == null) {
                if (Boolean.TRUE.equals(param.getRequired())) {
                    throw new ArgumentException("缺少必填参数[" + name + "]");
                }
                continue;
            }
            var type = param.getType() == null ? DyApiParamTypeEnum.STRING : param.getType();
            if (!matchesType(value, type)) {
                throw new ArgumentException("参数[" + name + "]类型应为" + type);
            }
            if (param.getEnums() != null && !param.getEnums().isEmpty()
                    && param.getEnums().stream().noneMatch(item -> Objects.equals(item, value)
                    || Objects.equals(String.valueOf(item), String.valueOf(value)))) {
                throw new ArgumentException("参数[" + name + "]取值不在允许范围内");
            }
        }
    }

    /**
     * 按接口类型转换执行入参
     *
     * @param dto     接口配置
     * @param args    工具参数（可为空）
     * @param maxRows 工具行数上限（仅约束表绑定列表的分页大小，可为空）
     * @return 转换后的执行入参
     */
    public static ExecutionArgs toExecution(SysDyApiDTO dto, Map<String, Object> args, Integer maxRows) {
        var safeArgs = args == null ? Map.<String, Object>of() : args;
        var apiType = dto.getApiType() == null ? DyApiTypeEnum.SCRIPT : dto.getApiType();
        return switch (apiType) {
            case TABLE -> tableArgs(dto, safeArgs, maxRows);
            case SQL -> sqlArgs(dto, safeArgs);
            //脚本上下文：body=参数JSON、jsonBody=参数对象、args=参数对象原样
            case SCRIPT -> new ExecutionArgs(Map.of(), JsonUtils.serialize(safeArgs), Map.of());
            //数据处理流：与手写SQL同形状，标量进 query、HEADER 位置参数入 header、整体 JSON 进 body，流入流程变量通道
            case DATA_FLOW -> sqlArgs(dto, safeArgs);
        };
    }

    /**
     * 表绑定：标量参数进 query；列表补分页上限；新增/修改/删除同时把参数原样作为 body
     *
     * @param dto     接口配置
     * @param args    工具参数
     * @param maxRows 行数上限
     * @return 执行入参
     */
    private static ExecutionArgs tableArgs(SysDyApiDTO dto, Map<String, Object> args, Integer maxRows) {
        var query = scalarQuery(args);
        var crudType = dto.getCrudType();
        var body = crudType == null || crudType == DyApiCrudEnum.LIST || crudType == DyApiCrudEnum.DETAIL
                ? null : JsonUtils.serialize(args);
        if (crudType == DyApiCrudEnum.LIST && maxRows != null && maxRows > 0) {
            var current = parseInt(query.get("pageSize"));
            var limited = current == null ? maxRows : Math.min(current, maxRows);
            query.put("pageSize", String.valueOf(limited));
        }
        return new ExecutionArgs(query, body, Map.of());
    }

    /**
     * 手写SQL：标量参数进 query（值字符串化）与 body（JSON 原文），HEADER 位置参数进 header
     *
     * @param dto  接口配置
     * @param args 工具参数
     * @return 执行入参
     */
    private static ExecutionArgs sqlArgs(SysDyApiDTO dto, Map<String, Object> args) {
        var query = scalarQuery(args);
        var header = new LinkedHashMap<String, String>();
        if (dto.getParams() != null) {
            for (var param : dto.getParams()) {
                if (param == null || param.getLocation() != DyApiParamLocationEnum.HEADER) {
                    continue;
                }
                var value = args.get(param.getName());
                if (value != null) {
                    header.put(param.getName(), stringValue(value));
                }
            }
        }
        var body = args.isEmpty() ? null : JsonUtils.serialize(args);
        return new ExecutionArgs(query, body, header);
    }

    /**
     * 标量参数转查询参数（对象/数组值不参与查询键，避免把结构值当成过滤条件）
     *
     * @param args 工具参数
     * @return 查询参数
     */
    private static Map<String, String> scalarQuery(Map<String, Object> args) {
        var query = new LinkedHashMap<String, String>();
        args.forEach((key, value) -> {
            if (value instanceof Map || value instanceof List) {
                return;
            }
            if (value != null) {
                query.put(key, stringValue(value));
            }
        });
        return query;
    }

    /**
     * 值字符串化：布尔 true/false、数字原样、其它 toString
     *
     * @param value 参数值
     * @return 字符串值
     */
    static String stringValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool.toString();
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return String.valueOf(value);
    }

    /**
     * 宽松类型匹配：数字/布尔接受字符串形式（表单来源与模型生成常为字符串）
     *
     * @param value 参数值
     * @param type  期望类型
     * @return true=匹配
     */
    static boolean matchesType(Object value, DyApiParamTypeEnum type) {
        return switch (type) {
            case STRING -> true;
            case BOOLEAN -> value instanceof Boolean
                    || (value instanceof String text && ("true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)));
            case INTEGER -> value instanceof Integer || value instanceof Long || value instanceof Short
                    || (value instanceof String text && text.matches("-?\\d+"));
            case NUMBER -> value instanceof Number
                    || (value instanceof String text && text.matches("-?\\d+(\\.\\d+)?"));
            case OBJECT -> value instanceof Map;
            case ARRAY -> value instanceof List;
        };
    }

    /**
     * 解析分页大小
     *
     * @param text 文本
     * @return 数字；非法或为空时返回 null
     */
    private static Integer parseInt(String text) {
        if (StringUtils.isEmpty(text)) {
            return null;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}