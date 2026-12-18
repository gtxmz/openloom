package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.Row;
import org.noear.solon.expression.snel.SnEL;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 行级表达式求值上下文：变量通道（含系统变量与触发入参）+ 当前行列（列名平铺 + {@code row} 命名空间，行值优先）。
 * <p>求值上下文为只读懒视图：按 key 逐次查找（列值 → {@code row} → 变量通道），不复制变量表与行 Map。
 * 列名下标由调用方按“一次 handle 一次”预构建，逐行仅分配一个轻量视图对象。</p>
 *
 * @since 0.0.1
 */
public final class RowContexts {

    private RowContexts() {
    }

    /**
     * 构建行级求值上下文（逐次调用场景：内部按列预构建下标）
     *
     * @param vars    变量通道
     * @param columns 列结构
     * @param row     当前行
     * @return 求值上下文
     */
    public static Map<String, Object> of(Map<String, Object> vars, List<ColumnSchema> columns, Row row) {
        return new RowScope(vars, indexOf(columns), columns, row);
    }

    /**
     * 构建行级求值上下文（行级热路径：列名下标由调用方预构建）
     *
     * @param vars    变量通道
     * @param index   列名 → 列下标
     * @param columns 列结构
     * @param row     当前行
     * @return 求值上下文（同时可作 SnEL 的 {@link Function} 上下文）
     */
    public static RowScope of(Map<String, Object> vars, Map<String, Integer> index, List<ColumnSchema> columns, Row row) {
        return new RowScope(vars, index, columns, row);
    }

    /**
     * 构建列名到列下标的索引（列名重复时后者覆盖，与行 Map 的覆盖语义一致）
     *
     * @param columns 列结构
     * @return 列名 → 列下标
     */
    public static Map<String, Integer> indexOf(List<ColumnSchema> columns) {
        Map<String, Integer> index = new LinkedHashMap<>(Math.max(4, columns.size() * 2));
        for (int i = 0; i < columns.size(); i++) {
            index.put(columns.get(i).name(), i);
        }
        return index;
    }

    /**
     * 行级表达式求值
     *
     * @param expression 表达式（不含 {{ }}）
     * @param vars       变量通道
     * @param columns    列结构
     * @param row        当前行
     * @return 求值结果
     */
    public static Object eval(String expression, Map<String, Object> vars, List<ColumnSchema> columns, Row row) {
        return SnEL.eval(expression, of(vars, columns, row));
    }

    /**
     * 行级只读懒视图：同时实现 Map（供模板渲染/Map 版求值直接取数）与 Function（供预编译表达式求值）。
     */
    public static final class RowScope extends AbstractMap<String, Object> implements Function<String, Object> {
        /**
         * 变量通道
         */
        private final Map<String, Object> vars;
        /**
         * 列名 → 列下标
         */
        private final Map<String, Integer> index;
        /**
         * 列结构
         */
        private final List<ColumnSchema> columns;
        /**
         * 当前行
         */
        private final Row row;
        /**
         * row 命名空间视图（按需构建）
         */
        private Map<String, Object> rowView;

        /**
         * 构造行级视图
         *
         * @param vars    变量通道
         * @param index   列名 → 列下标
         * @param columns 列结构
         * @param row     当前行
         */
        RowScope(Map<String, Object> vars, Map<String, Integer> index, List<ColumnSchema> columns, Row row) {
            this.vars = vars;
            this.index = index;
            this.columns = columns;
            this.row = row;
        }

        @Override
        public Object get(Object key) {
            if (!(key instanceof String name)) {
                return null;
            }
            if ("row".equals(name)) {
                return rowView();
            }
            Integer position = index.get(name);
            if (position != null) {
                return position < row.size() ? row.get(position) : null;
            }
            return vars.get(name);
        }

        @Override
        public boolean containsKey(Object key) {
            if (!(key instanceof String name)) {
                return false;
            }
            return "row".equals(name) || index.containsKey(name) || vars.containsKey(name);
        }

        @Override
        public Object apply(String name) {
            return get(name);
        }

        /**
         * 完整展开视图（仅在调用方遍历 Map 时构建，求值路径不触发；不复制变量表，按 key 动态取值）
         *
         * @return 键值条目集
         */
        @Override
        public Set<Entry<String, Object>> entrySet() {
            Set<String> keys = new LinkedHashSet<>(vars.keySet());
            for (ColumnSchema column : columns) {
                keys.add(column.name());
            }
            keys.add("row");
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<String, Object>> iterator() {
                    Iterator<String> names = keys.iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return names.hasNext();
                        }

                        @Override
                        public Entry<String, Object> next() {
                            String name = names.next();
                            return new AbstractMap.SimpleEntry<>(name, get(name));
                        }
                    };
                }

                @Override
                public int size() {
                    return keys.size();
                }
            };
        }

        /**
         * row 命名空间：列名 → 列值的按需视图
         *
         * @return 行 Map
         */
        private Map<String, Object> rowView() {
            Map<String, Object> view = rowView;
            if (view == null) {
                view = new LinkedHashMap<>();
                for (int i = 0; i < columns.size() && i < row.size(); i++) {
                    view.put(columns.get(i).name(), row.get(i));
                }
                rowView = view;
            }
            return view;
        }
    }
}
