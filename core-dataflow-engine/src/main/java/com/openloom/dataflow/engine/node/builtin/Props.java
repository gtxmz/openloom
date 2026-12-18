package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 节点配置解析工具：把 JSON 文本或已反序列化的 List/Map 配置统一为强类型结构（配置来自画布 JSON，需容错）。
 *
 * @since 0.0.1
 */
public final class Props {

    private Props() {
    }

    /**
     * 解析字符串清单配置（支持 JSON 数组文本、逗号分隔文本、List）
     *
     * @param value 配置值
     * @return 字符串清单（无配置为空清单）
     */
    public static List<String> stringList(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
            return result;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return List.of();
        }
        if (text.startsWith("[")) {
            try {
                List<?> list = JsonUtils.deserialize(text);
                List<String> result = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item != null) {
                        result.add(String.valueOf(item));
                    }
                }
                return result;
            } catch (Exception e) {
                throw new BusinessException("配置格式错误：期望 JSON 字符串数组，实际为 " + text);
            }
        }
        List<String> result = new ArrayList<>();
        for (String part : text.split(",")) {
            if (!part.isBlank()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    /**
     * 解析对象清单配置（JSON 数组文本或 List<Map>）
     *
     * @param value 配置值
     * @return 对象清单（无配置为空清单）
     */
    public static List<Map<String, Object>> objectList(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            List<Map<String, Object>> result = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> typed = new LinkedHashMap<>();
                    map.forEach((key, val) -> typed.put(String.valueOf(key), val));
                    result.add(typed);
                }
            }
            return result;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return List.of();
        }
        try {
            List<?> list = JsonUtils.deserialize(text);
            List<Map<String, Object>> result = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> typed = new LinkedHashMap<>();
                    map.forEach((key, val) -> typed.put(String.valueOf(key), val));
                    result.add(typed);
                }
            }
            return result;
        } catch (Exception e) {
            throw new BusinessException("配置格式错误：期望 JSON 对象数组，实际为 " + text);
        }
    }

    /**
     * 行数据解析（JSON 数组：对象行按列名取值，数组行按列序取值）
     *
     * @param value 配置值（JSON 数组文本或 List）
     * @param columns 列序（数组行与列名顺序对应）
     * @return 行数据清单（每行为按列序的 Object[]）
     */
    public static List<Object[]> rows(Object value, List<String> columns) {
        if (value == null) {
            return List.of();
        }
        Object parsed = value;
        if (value instanceof String text) {
            if (text.isBlank()) {
                return List.of();
            }
            try {
                parsed = JsonUtils.deserialize(text);
            } catch (Exception e) {
                throw new BusinessException("配置格式错误：期望 JSON 数组行数据");
            }
        }
        if (!(parsed instanceof List<?> list)) {
            throw new BusinessException("配置格式错误：期望 JSON 数组行数据");
        }
        List<Object[]> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Object[] row = new Object[columns.size()];
                for (int i = 0; i < columns.size(); i++) {
                    row[i] = map.get(columns.get(i));
                }
                result.add(row);
            } else if (item instanceof List<?> values) {
                Object[] row = new Object[columns.size()];
                for (int i = 0; i < columns.size() && i < values.size(); i++) {
                    row[i] = values.get(i);
                }
                result.add(row);
            } else {
                throw new BusinessException("配置格式错误：行数据必须是对象或数组");
            }
        }
        return result;
    }

    /**
     * 解析键值对配置（JSON 对象文本或 Map；值统一转字符串，保留原文本供模板渲染）
     *
     * @param value 配置值
     * @return 键值对（无配置为空映射）
     */
    public static Map<String, String> stringMap(Object value) {
        if (value == null) {
            return Map.of();
        }
        Object parsed = value;
        if (value instanceof String text) {
            if (text.isBlank()) {
                return Map.of();
            }
            try {
                parsed = JsonUtils.deserialize(text);
            } catch (Exception e) {
                throw new BusinessException("配置格式错误：期望 JSON 对象");
            }
        }
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new BusinessException("配置格式错误：期望 JSON 对象");
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, val) -> {
            if (key != null && val != null) {
                result.put(String.valueOf(key), String.valueOf(val));
            }
        });
        return result;
    }

    /**
     * 读取列名清单（兼容 List 与 JSON 文本）
     *
     * @param value 配置值
     * @return 键清单（首行对象的键序）
     */
    public static List<String> keysOfFirstRow(Object value) {
        if (value instanceof String text) {
            try {
                value = JsonUtils.deserialize(text);
            } catch (Exception e) {
                return List.of();
            }
        }
        if (value instanceof List<?> list && !list.isEmpty() && list.getFirst() instanceof Map<?, ?> map) {
            List<String> keys = new ArrayList<>(map.size());
            map.keySet().forEach(key -> keys.add(String.valueOf(key)));
            return keys;
        }
        return Collections.emptyList();
    }
}
