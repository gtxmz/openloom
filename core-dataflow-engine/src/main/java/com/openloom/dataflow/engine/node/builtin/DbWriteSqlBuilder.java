package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * 数据库输出节点的写入语句构建器（纯函数，实际执行由宿主侧写节点做参数化绑定）。
 * <p>表名与列名 100% 按方言引用标识符拼接，值一律以 {@code ?} 参数化；UPSERT 为「UPDATE + INSERT」两段，
 * 以换行分隔，绑定顺序与列顺序（{@code targetToSource} 键顺序）保持不变。</p>
 *
 * @since 0.0.1
 */
public final class DbWriteSqlBuilder {
    /**
     * 写入模式：新增
     */
    public static final String MODE_INSERT = "INSERT";
    /**
     * 写入模式：按键更新
     */
    public static final String MODE_UPDATE_BY_KEY = "UPDATE_BY_KEY";
    /**
     * 写入模式：按键存在更新否则新增
     */
    public static final String MODE_UPSERT = "UPSERT";
    /**
     * 写入模式：按键删除
     */
    public static final String MODE_DELETE_BY_KEY = "DELETE_BY_KEY";

    private DbWriteSqlBuilder() {
    }

    /**
     * 构建写入语句（UPSERT 返回两段，以换行分隔）
     *
     * @param dialect        数据库方言（表名/列名按此引用）
     * @param schema         模式/命名空间，可为空（空=连接默认模式）
     * @param table          目标表名
     * @param mode           写入模式（空=INSERT）
     * @param targetToSource 目标列 → 输入列下标（列顺序即绑定顺序）
     * @param keyTargets     主键目标列（UPDATE/UPSERT/DELETE 必填）
     * @return 语句
     * @throws BusinessException 需要主键的模式缺少主键列时抛出
     */
    public static String build(DynamicDatabase dialect, String schema, String table, String mode,
                               LinkedHashMap<String, Integer> targetToSource, List<String> keyTargets) {
        AssertUtils.notNull(dialect, "数据库方言未解析");
        AssertUtils.isFalse(table == null || table.isBlank(), "目标表名不能为空");
        var targets = targetToSource == null ? new LinkedHashMap<String, Integer>() : targetToSource;
        var keys = keyTargets == null ? List.<String>of() : keyTargets;
        var normalized = normalize(mode);
        var quotedTable = qualified(dialect, schema, table);
        if (MODE_DELETE_BY_KEY.equals(normalized)) {
            assertKeys(keys, normalized);
            return "DELETE FROM " + quotedTable + " WHERE " + keyClause(dialect, keys);
        }
        var setColumns = new ArrayList<String>();
        for (var column : targets.keySet()) {
            if (!keys.contains(column)) {
                setColumns.add(column);
            }
        }
        if (MODE_UPDATE_BY_KEY.equals(normalized)) {
            assertKeys(keys, normalized);
            return "UPDATE " + quotedTable + " SET " + setAssignment(dialect, setColumns)
                    + " WHERE " + keyClause(dialect, keys);
        }
        var insert = "INSERT INTO " + quotedTable + " (" + quotedList(dialect, targets.keySet())
                + ") VALUES (" + placeholders(targets.size()) + ")";
        if (MODE_UPSERT.equals(normalized)) {
            assertKeys(keys, normalized);
            return "UPDATE " + quotedTable + " SET " + setAssignment(dialect, setColumns)
                    + " WHERE " + keyClause(dialect, keys) + "\n" + insert;
        }
        return insert;
    }

    /**
     * 规范化写入模式（空=INSERT，未知模式报错）
     *
     * @param mode 写入模式
     * @return 规范化的模式
     * @throws BusinessException 模式不受支持时抛出
     */
    private static String normalize(String mode) {
        if (mode == null || mode.isBlank()) {
            return MODE_INSERT;
        }
        var normalized = mode.trim().toUpperCase(Locale.ROOT);
        if (!MODE_INSERT.equals(normalized) && !MODE_UPDATE_BY_KEY.equals(normalized)
                && !MODE_UPSERT.equals(normalized) && !MODE_DELETE_BY_KEY.equals(normalized)) {
            throw new BusinessException("数据库输出节点写入模式不支持: " + mode);
        }
        return normalized;
    }

    /**
     * 校验主键列（按键模式必填）
     *
     * @param keys 主键列
     * @param mode 模式（报错用）
     */
    private static void assertKeys(List<String> keys, String mode) {
        AssertUtils.isFalse(keys.isEmpty(), "数据库输出节点" + mode + "模式未配置主键列");
    }

    /**
     * 限定表名（按方言逐段引用）
     *
     * @param dialect 数据库方言
     * @param schema  模式/命名空间，可为空
     * @param table   表名
     * @return 限定名
     */
    private static String qualified(DynamicDatabase dialect, String schema, String table) {
        return schema == null || schema.isBlank()
                ? dialect.quote(table) : dialect.quote(schema.trim()) + "." + dialect.quote(table);
    }

    /**
     * SET 子句（列名按方言引用）
     *
     * @param dialect 数据库方言
     * @param columns 列名
     * @return SET 内容
     */
    private static String setAssignment(DynamicDatabase dialect, List<String> columns) {
        var parts = new ArrayList<String>(columns.size());
        for (var column : columns) {
            parts.add(dialect.quote(column) + " = ?");
        }
        return String.join(", ", parts);
    }

    /**
     * 主键条件子句（列名按方言引用）
     *
     * @param dialect 数据库方言
     * @param keys    主键列
     * @return 条件内容
     */
    private static String keyClause(DynamicDatabase dialect, List<String> keys) {
        var parts = new ArrayList<String>(keys.size());
        for (var key : keys) {
            parts.add(dialect.quote(key) + " = ?");
        }
        return String.join(" AND ", parts);
    }

    /**
     * 列清单（按方言引用）
     *
     * @param dialect 数据库方言
     * @param columns 列名
     * @return 引用后的列清单
     */
    private static String quotedList(DynamicDatabase dialect, java.util.Collection<String> columns) {
        var parts = new ArrayList<String>(columns.size());
        for (var column : columns) {
            parts.add(dialect.quote(column));
        }
        return String.join(", ", parts);
    }

    /**
     * 占位符串
     *
     * @param count 个数
     * @return 占位符
     */
    private static String placeholders(int count) {
        var parts = new ArrayList<String>(count);
        for (var i = 0; i < count; i++) {
            parts.add("?");
        }
        return String.join(", ", parts);
    }
}
