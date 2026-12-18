package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 节点配置中的表定位解析（DB 读取/写入节点共用）。
 * <p>兼容三种存储形态：选表控件对象（Map）、JSON 文本、纯字符串（历史配置与写互斥推导）；
 * 写入节点另支持「自动建表」模式（模式名 + 新表名），统一在这里解析，避免各节点各自实现导致口径漂移。</p>
 *
 * @since 0.0.1
 */
public final class TableRefs {
    /**
     * 目标表模式：已存在表（默认）
     */
    public static final String MODE_EXISTING = "EXISTING";
    /**
     * 目标表模式：自动建表
     */
    public static final String MODE_CREATE = "CREATE";
    /**
     * 合法标识符正则（字母/下划线开头，仅字母/数字/下划线）
     */
    public static final String IDENTIFIER_PATTERN = "^[A-Za-z_][A-Za-z0-9_]*$";
    /**
     * 合法标识符
     */
    private static final Pattern IDENTIFIER = Pattern.compile(IDENTIFIER_PATTERN);

    private TableRefs() {
    }

    /**
     * 表定位（目录/模式/表名，按选表控件的命名空间选择结果）
     *
     * @param catalog 目录名，可空
     * @param schema  模式名，可空
     * @param table   表名
     */
    public record TableRef(String catalog, String schema, String table) {

        /**
         * 是否未选择表
         *
         * @return 未选择返回 true
         */
        public boolean empty() {
            return table == null || table.isBlank();
        }
    }

    /**
     * 解析表定位（支持 Map / JSON 文本 / 纯字符串）
     *
     * @param raw 原始配置值
     * @return 表定位（未配置时各字段为 null）
     * @throws BusinessException 配置格式错误时抛出
     */
    public static TableRef parse(Object raw) {
        if (raw == null) {
            return new TableRef(null, null, null);
        }
        if (raw instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>();
            rawMap.forEach((key, value) -> copy.put(String.valueOf(key), value));
            return ofMap(copy);
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty() || Objects.equals(text, "null")) {
            return new TableRef(null, null, null);
        }
        if (text.startsWith("{")) {
            try {
                Map<String, Object> map = JsonUtils.deserialize(text);
                if (map == null) {
                    return new TableRef(null, null, null);
                }
                return ofMap(map);
            } catch (Exception e) {
                throw new BusinessException("选表配置格式错误：期望包含 catalog/schema/table 的对象");
            }
        }
        return new TableRef(null, null, text);
    }

    /**
     * 解析表定位（推导类场景使用，格式错误按未配置处理，不打断流程）
     *
     * @param raw 原始配置值
     * @return 表定位
     */
    public static TableRef parseQuiet(Object raw) {
        try {
            return parse(raw);
        } catch (Exception e) {
            return new TableRef(null, null, null);
        }
    }

    /**
     * 按属性键解析表定位
     *
     * @param properties 节点配置
     * @param key        属性键
     * @return 表定位
     */
    public static TableRef of(Map<String, Object> properties, String key) {
        return parse(properties == null ? null : properties.get(key));
    }

    /**
     * 解析写入节点的目标表（已存在表 / 自动建表）
     *
     * @param properties 节点配置
     * @return 表定位
     */
    public static TableRef ofForWrite(Map<String, Object> properties) {
        Map<String, Object> props = properties == null ? Map.of() : properties;
        String mode = props.get("tableMode") == null ? "" : String.valueOf(props.get("tableMode")).trim();
        if (MODE_CREATE.equalsIgnoreCase(mode)) {
            return new TableRef(null, trimToNull(props.get("targetSchema")), trimToNull(props.get("targetTable")));
        }
        return of(props, "table");
    }

    /**
     * 物理限定名（只拼 schema.table，catalog 由连接定位）
     *
     * @param ref 表定位
     * @return 限定名；未选择表时为空串
     */
    public static String qualifiedName(TableRef ref) {
        if (ref == null || ref.empty()) {
            return "";
        }
        return ref.schema() == null || ref.schema().isBlank() ? ref.table() : ref.schema() + "." + ref.table();
    }

    /**
     * 是否合法标识符（表名/模式名/列名）
     *
     * @param name 名称
     * @return 合法返回 true
     */
    public static boolean validIdentifier(String name) {
        return name != null && IDENTIFIER.matcher(name).matches();
    }

    /**
     * Map 转表定位
     *
     * @param map 配置 Map
     * @return 表定位
     */
    private static TableRef ofMap(Map<String, Object> map) {
        return new TableRef(trimToNull(map.get("catalog")), trimToNull(map.get("schema")),
                trimToNull(map.get("table")));
    }

    /**
     * 配置值转去空白文本（空串与 "null" 视为未配置）
     *
     * @param value 配置值
     * @return 文本或 null
     */
    private static String trimToNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() || Objects.equals(text, "null") ? null : text;
    }
}
