package com.openloom.core.domain.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ViewBranch;
import com.openloom.core.domain.bizDesign.ViewColumn;
import com.openloom.core.domain.bizDesign.ViewColumnSource;
import com.openloom.core.domain.bizDesign.ViewConfig;
import com.openloom.core.domain.bizDesign.ViewFilterGroup;
import com.openloom.core.domain.bizDesign.ViewFilterItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;

/**
 * 数据库视图 SELECT 生成器（仅服务视图配置态定义；手写 SQL 不经过本类）
 * <p>静态纯函数：输入方言、视图配置与各源表的物理列元数据，输出各分支 UNION ALL 拼接的 SELECT 文本。
 * 配置校验与生成共用同一入口，问题一次性全量报出（与表导入的字段收集风格一致），
 * 任何一处有错都不产出半成品 SQL。</p>
 * <p>注入面：无自由 SQL——标识符走 {@link DynamicDatabase#quote}、常量走类型化
 * {@link DynamicDatabase#sqlLiteral}、算子走枚举白名单、源表必须以列元数据形式传入（查不到即报错）。</p>
 */
public final class DynamicViewSqlBuilder {

    /**
     * 过滤算子白名单（与前端 ConditionGroupEditor 的 ConditionOperator 逐字一致；
     * fset/jset 属于运行态多值算子，不参与视图过滤）
     */
    private static final Set<String> FILTER_OPS = Set.of("eq", "ne", "like", "notLike", "gt", "ge", "lt", "le",
            "in", "notIn", "between", "isNull", "isNotNull");

    /**
     * 列与列比较（valueType=FIELD）可用的二元算子
     */
    private static final Set<String> BINARY_OPS = Set.of("eq", "ne", "gt", "ge", "lt", "le");

    /**
     * 输出列支持的业务类型（对齐 BizDataService.toColumn 的标量子集；
     * OBJECT/数组类型/BILL_NO 属于业务表运行态语义，视图不承载）
     */
    private static final Set<String> COLUMN_TYPES = Set.of("ID", "INTEGER", "DECIMAL", "TEXT", "LONG_TEXT",
            "DATE", "TIME", "DATETIME", "BOOLEAN", "CODE");

    private DynamicViewSqlBuilder() {
    }

    /**
     * 校验配置并生成权威 SELECT（各分支 UNION ALL 拼接）
     *
     * @param dialect       数据库方言
     * @param config        视图配置态定义
     * @param sourceColumns 源表物理列元数据：源表名 → 列清单（由调用方经 DynamicTableFacade.importColumns 读取）
     * @return SELECT 语句文本
     * @throws ArgumentException 配置存在问题时抛出（一次性列出全部问题，便于一次修正）
     */
    public static String buildSelect(DynamicDatabase dialect, ViewConfig config,
                                     Map<String, List<PhysicalTableColumn>> sourceColumns) {
        var problems = new ArrayList<String>();
        var columns = config.getColumns() == null ? List.<ViewColumn>of() : config.getColumns();
        var branches = config.getBranches() == null ? List.<ViewBranch>of() : config.getBranches();
        if (columns.isEmpty()) {
            problems.add("视图必须至少定义一个输出列");
        }
        if (branches.isEmpty()) {
            problems.add("视图必须至少定义一个数据分支");
        }
        validateColumns(columns, problems);
        var selects = new ArrayList<String>();
        var columnFamilies = new ArrayList<List<ViewFamily>>(columns.size());
        var columnFamilyBranchSeqs = new ArrayList<List<Integer>>(columns.size());
        for (int c = 0; c < columns.size(); c++) {
            columnFamilies.add(new ArrayList<>());
            columnFamilyBranchSeqs.add(new ArrayList<>());
        }
        for (int i = 0; i < branches.size(); i++) {
            var branch = branches.get(i);
            var branchColumns = branch.getTable() == null ? null : sourceColumns.get(branch.getTable());
            if (branchColumns == null || branchColumns.isEmpty()) {
                problems.add("分支" + (i + 1) + "：源表[" + branch.getTable() + "]不存在或未提供列元数据");
                continue;
            }
            var select = buildBranch(dialect, i + 1, branch, columns, indexColumns(branchColumns), problems);
            if (select != null) {
                selects.add(select.sql());
                for (int c = 0; c < columns.size(); c++) {
                    columnFamilies.get(c).add(select.families().get(c));
                    columnFamilyBranchSeqs.get(c).add(i + 1);
                }
            }
        }
        collectFamilyProblems(columns, columnFamilies, columnFamilyBranchSeqs, problems);
        if (!problems.isEmpty()) {
            throw new ArgumentException("视图配置有误：" + String.join("；", problems));
        }
        return String.join(" union all ", selects);
    }

    /**
     * 校验同一输出列在各分支的实际表达式类型族是否一致：UNION ALL 要求同列可比较，
     * Oracle/DB2/PG/H2 在族不一致时建视图直接报错，MySQL 则把 {@code 'abc'} 静默转成 0（视图能建但数据错）。
     *
     * <p>只比族（数值/字符串/时间），不拦同族内部差异（varchar 长 vs clob、date vs timestamp）。</p>
     *
     * @param columns     输出列清单
     * @param families    每列在各分支的表达式族（与 branchSeqs 一一对应）
     * @param branchSeqs  每列各表达式族所属的分支序号
     * @param problems    问题收集器
     */
    private static void collectFamilyProblems(List<ViewColumn> columns, List<List<ViewFamily>> families,
                                              List<List<Integer>> branchSeqs, List<String> problems) {
        for (int c = 0; c < columns.size(); c++) {
            var columnFamilies = families.get(c);
            if (columnFamilies.size() < 2) {
                continue;
            }
            var first = columnFamilies.getFirst();
            for (int j = 1; j < columnFamilies.size(); j++) {
                if (columnFamilies.get(j) != first) {
                    problems.add("分支" + branchSeqs.get(c).get(j) + " 与 分支" + branchSeqs.get(c).getFirst()
                            + " 的输出列[" + columns.get(c).getName() + "]类型族不一致（" + first.label() + "与"
                            + columnFamilies.get(j).label() + "），严格类型库建视图会直接报错");
                    break;
                }
            }
        }
    }

    /**
     * 校验输出列清单：列名格式/忽略大小写去重/必须含 id/类型在支持清单内
     *
     * @param columns  输出列清单
     * @param problems 问题收集器
     */
    private static void validateColumns(List<ViewColumn> columns, List<String> problems) {
        var seen = new java.util.HashSet<String>();
        boolean hasId = false;
        for (var col : columns) {
            var name = col.getName() == null ? "" : col.getName().trim();
            if (!BizDesignFieldConstants.FIELD_KEY_PATTERN.matcher(name).matches()) {
                problems.add("输出列名[" + name + "]不合法（字母开头，仅字母/数字/下划线，50 字以内）");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                problems.add("输出列名[" + name + "]重复（忽略大小写）");
            }
            if ("id".equals(name.toLowerCase(Locale.ROOT))) {
                hasId = true;
            }
            if (!COLUMN_TYPES.contains(col.getType() == null ? "" : col.getType())) {
                problems.add("输出列[" + name + "]类型[" + col.getType() + "]不支持");
            }
        }
        if (!hasId) {
            problems.add("输出列必须包含[id]列（分页排序与 OBJECT 引用解析均依赖主键）");
        }
    }

    /**
     * 生成单个分支的 SELECT 表达式段（输出列映射 + 源表 + 可选过滤）
     *
     * @param dialect      数据库方言
     * @param seq          分支序号（从 1 起，报错定位用）
     * @param branch       分支定义
     * @param columns      输出列清单（决定 SELECT 表达式的数量与顺序）
     * @param tableColumns 分支源表列元数据（键为列名小写）
     * @param problems     问题收集器
     * @return 分支 SELECT 文本与各输出列的表达式族；该分支有错时返回 null（问题已计入收集器）
     */
    private static BranchSelect buildBranch(DynamicDatabase dialect, int seq, ViewBranch branch, List<ViewColumn> columns,
                                            Map<String, PhysicalTableColumn> tableColumns, List<String> problems) {
        var expressions = new ArrayList<String>(columns.size());
        var families = new ArrayList<ViewFamily>(columns.size());
        for (var col : columns) {
            var source = branch.getMapping() == null ? null : branch.getMapping().get(col.getName());
            var kind = source == null ? null : source.getKind();
            String expr;
            ViewFamily family;
            if (source == null || "null".equals(kind)) {
                expr = dialect.nullLiteral(toColumn(col));
                family = ViewFamily.of(toKind(col.getType()));
            } else if ("column".equals(kind)) {
                var srcName = source.getColumn() == null ? "" : source.getColumn().trim();
                var physical = tableColumns.get(srcName.toLowerCase(Locale.ROOT));
                if (physical == null) {
                    problems.add("分支" + seq + "：输出列[" + col.getName() + "]映射的源列[" + srcName
                            + "]在源表[" + branch.getTable() + "]中不存在");
                    return null;
                }
                var mapping = PhysicalTypeMapper.map(dialect, physical.typeName(), physical.size(), physical.scale());
                if (mapping == null) {
                    problems.add("分支" + seq + "：输出列[" + col.getName() + "]映射的源列[" + srcName
                            + "]类型[" + physical.typeName() + "]无法识别，不能参与 UNION ALL");
                    return null;
                }
                expr = dialect.quote(physical.name());
                family = ViewFamily.of(mapping.kind());
            } else if ("const".equals(kind)) {
                if (source.getValue() == null) {
                    problems.add("分支" + seq + "：输出列[" + col.getName() + "]为常量映射但值缺失");
                    return null;
                }
                try {
                    expr = dialect.sqlLiteral(toKind(col.getType()), source.getValue());
                } catch (ArgumentException e) {
                    problems.add("分支" + seq + "：输出列[" + col.getName() + "]常量值有误，" + e.getMessage());
                    return null;
                }
                family = ViewFamily.of(toKind(col.getType()));
            } else {
                problems.add("分支" + seq + "：输出列[" + col.getName() + "]来源类型[" + kind + "]不合法（column/const/null）");
                return null;
            }
            expressions.add(expr + " as " + dialect.quote(col.getName()));
            families.add(family);
        }
        var sb = new StringBuilder("select ").append(String.join(", ", expressions))
                .append(" from ").append(dialect.quote(branch.getTable()));
        var where = buildFilter(dialect, seq, branch.getTable(), branch.getFilter(), tableColumns, problems);
        if (!where.isEmpty()) {
            sb.append(" where ").append(where);
        }
        return new BranchSelect(sb.toString(), families);
    }

    /**
     * 递归生成条件组 SQL（AND/OR 嵌套；空组返回空串，顶层空串表示该分支不过滤）
     *
     * @param dialect      数据库方言
     * @param seq          分支序号（报错定位用）
     * @param table        分支源表名（报错定位用）
     * @param filter       条件组
     * @param tableColumns 分支源表列元数据（键为列名小写）
     * @param problems     问题收集器
     * @return 条件 SQL；无条件时为空串
     */
    private static String buildFilter(DynamicDatabase dialect, int seq, String table, ViewFilterGroup filter,
                                      Map<String, PhysicalTableColumn> tableColumns, List<String> problems) {
        if (filter == null) {
            return "";
        }
        var parts = new ArrayList<String>();
        if (filter.getItems() != null) {
            for (var item : filter.getItems()) {
                var part = buildFilterItem(dialect, seq, table, item, tableColumns, problems);
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
        }
        if (filter.getGroups() != null) {
            for (var sub : filter.getGroups()) {
                var subSql = buildFilter(dialect, seq, table, sub, tableColumns, problems);
                if (!subSql.isEmpty()) {
                    parts.add("(" + subSql + ")");
                }
            }
        }
        if (parts.isEmpty()) {
            return "";
        }
        var logic = "OR".equalsIgnoreCase(filter.getLogic()) ? " or " : " and ";
        return String.join(logic, parts);
    }

    /**
     * 生成单个条件叶子的 SQL（字面量类型取自源列的物理类型映射，保证与列类型同族）
     *
     * @param dialect      数据库方言
     * @param seq          分支序号（报错定位用）
     * @param table        分支源表名（报错定位用）
     * @param item         条件叶子
     * @param tableColumns 分支源表列元数据（键为列名小写）
     * @param problems     问题收集器
     * @return 条件 SQL；该条有错时为空串（问题已计入收集器）
     */
    private static String buildFilterItem(DynamicDatabase dialect, int seq, String table, ViewFilterItem item,
                                          Map<String, PhysicalTableColumn> tableColumns, List<String> problems) {
        var field = item.getFieldKey() == null ? "" : item.getFieldKey().trim();
        var physical = tableColumns.get(field.toLowerCase(Locale.ROOT));
        if (physical == null) {
            problems.add("分支" + seq + "：过滤条件的字段[" + field + "]在源表[" + table + "]中不存在");
            return "";
        }
        var op = item.getOperator() == null ? "" : item.getOperator();
        if (!FILTER_OPS.contains(op)) {
            problems.add("分支" + seq + "：过滤条件的算子[" + op + "]不支持");
            return "";
        }
        var left = dialect.quote(physical.name());
        if ("isNull".equals(op)) {
            return left + " is null";
        }
        if ("isNotNull".equals(op)) {
            return left + " is not null";
        }
        if ("FIELD".equals(item.getValueType())) {
            return buildFieldCompare(dialect, seq, table, op, left, item.getValue(), tableColumns, problems);
        }
        var mapping = PhysicalTypeMapper.map(dialect, physical.typeName(), physical.size(), physical.scale());
        if (mapping == null) {
            problems.add("分支" + seq + "：过滤字段[" + field + "]的类型[" + physical.typeName() + "]无法识别，不能生成条件");
            return "";
        }
        var kind = mapping.kind();
        return switch (op) {
            case "in", "notIn" -> {
                var values = valueList(item.getValue());
                if (values.isEmpty()) {
                    problems.add("分支" + seq + "：算子[" + op + "]的值必须是非空数组");
                    yield "";
                }
                var literals = new ArrayList<String>();
                for (var v : values) {
                    literals.add(literal(dialect, seq, field, kind, v, problems));
                }
                yield left + ("in".equals(op) ? " in (" : " not in (") + String.join(", ", literals) + ")";
            }
            case "between" -> {
                var values = valueList(item.getValue());
                if (values.size() != 2) {
                    problems.add("分支" + seq + "：算子[between]的值必须是两元素数组");
                    yield "";
                }
                yield left + " between " + literal(dialect, seq, field, kind, values.get(0), problems)
                        + " and " + literal(dialect, seq, field, kind, values.get(1), problems);
            }
            case "like", "notLike" -> {
                if (item.getValue() == null) {
                    problems.add("分支" + seq + "：算子[" + op + "]的值不能为空");
                    yield "";
                }
                //文本列统一大小写不敏感（PG/Oracle/H2 默认敏感）：SQL 侧 lower(列)，模式串先转小写；
                //非文本列不能套 lower（PG 会报函数不存在）
                var caseInsensitive = kind == DynamicColumnKind.STRING || kind == DynamicColumnKind.LONG_TEXT;
                var text = String.valueOf(item.getValue());
                var pattern = "%" + (caseInsensitive ? text.toLowerCase(Locale.ROOT) : text) + "%";
                yield (caseInsensitive ? "lower(" + left + ")" : left)
                        + ("like".equals(op) ? " like " : " not like ")
                        + literal(dialect, seq, field, kind, pattern, problems);
            }
            default -> {
                if (item.getValue() == null) {
                    problems.add("分支" + seq + "：算子[" + op + "]的值不能为空");
                    yield "";
                }
                yield left + " " + sqlOperator(op) + " " + literal(dialect, seq, field, kind, item.getValue(), problems);
            }
        };
    }

    /**
     * 生成列与列比较的条件 SQL（valueType=FIELD）
     *
     * @param dialect      数据库方言
     * @param seq          分支序号（报错定位用）
     * @param table        分支源表名（报错定位用）
     * @param op           算子（已过白名单）
     * @param left         左侧列引用（已 quote）
     * @param target       目标列名（value 为目标源表列名）
     * @param tableColumns 分支源表列元数据（键为列名小写）
     * @param problems     问题收集器
     * @return 条件 SQL；该条有错时为空串
     */
    private static String buildFieldCompare(DynamicDatabase dialect, int seq, String table, String op, String left,
                                            Object target, Map<String, PhysicalTableColumn> tableColumns,
                                            List<String> problems) {
        if (!BINARY_OPS.contains(op)) {
            problems.add("分支" + seq + "：列与列比较仅支持算子 " + BINARY_OPS);
            return "";
        }
        var targetName = target == null ? "" : String.valueOf(target).trim();
        var targetPhysical = tableColumns.get(targetName.toLowerCase(Locale.ROOT));
        if (targetPhysical == null) {
            problems.add("分支" + seq + "：过滤条件的比较列[" + targetName + "]在源表[" + table + "]中不存在");
            return "";
        }
        return left + " " + sqlOperator(op) + " " + dialect.quote(targetPhysical.name());
    }

    /**
     * 常量值转 SQL 字面量（转换失败计入问题收集器）
     *
     * @param dialect   数据库方言
     * @param seq       分支序号（报错定位用）
     * @param field     字段名（报错定位用）
     * @param kind      字段语义类型（源列物理类型映射或输出列业务类型推导）
     * @param value     常量值
     * @param problems  问题收集器
     * @return SQL 字面量；转换失败时为空串
     */
    private static String literal(DynamicDatabase dialect, int seq, String field, DynamicColumnKind kind,
                                  Object value, List<String> problems) {
        try {
            return dialect.sqlLiteral(kind, value);
        } catch (ArgumentException e) {
            problems.add("分支" + seq + "：字段[" + field + "]的条件值有误，" + e.getMessage());
            return "";
        }
    }

    /**
     * 条件值取数组（in/notIn/between 必须数组，单值直接判错）
     *
     * @param value 条件值
     * @return 数组元素清单；非数组时为空清单
     */
    private static List<Object> valueList(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>(list);
        }
        return List.of();
    }

    /**
     * 算子转 SQL 运算符
     *
     * @param op 白名单内的算子
     * @return SQL 运算符
     */
    private static String sqlOperator(String op) {
        return switch (op) {
            case "eq" -> "=";
            case "ne" -> "<>";
            case "gt" -> ">";
            case "ge" -> ">=";
            case "lt" -> "<";
            case "le" -> "<=";
            default -> throw new ArgumentException("不支持的算子[" + op + "]");
        };
    }

    /**
     * 输出列业务类型 → 语义列类型（对齐 BizDataService.toColumn 的类型体系；
     * 未知类型在校验阶段已拦下，此处兜底按 STRING 参与类型翻译）
     *
     * @param type 输出列业务类型
     * @return 语义列类型
     */
    private static DynamicColumnKind toKind(String type) {
        return switch (type == null ? "" : type) {
            case "ID", "OBJECT" -> DynamicColumnKind.ID;
            case "INTEGER" -> DynamicColumnKind.INT;
            case "DECIMAL" -> DynamicColumnKind.DECIMAL;
            case "LONG_TEXT" -> DynamicColumnKind.LONG_TEXT;
            case "DATE" -> DynamicColumnKind.DATE;
            case "TIME" -> DynamicColumnKind.TIME;
            case "DATETIME" -> DynamicColumnKind.DATETIME;
            case "BOOLEAN" -> DynamicColumnKind.BOOLEAN;
            default -> DynamicColumnKind.STRING;
        };
    }

    /**
     * 输出列定义 → 语义列定义（供空值表达式按方言翻译物理类型）
     *
     * @param col 输出列定义
     * @return 语义列定义
     */
    private static DynamicColumn toColumn(ViewColumn col) {
        var column = DynamicColumn.of(col.getName() == null ? "" : col.getName(), toKind(col.getType()));
        if (col.getLength() != null) {
            column.length(col.getLength());
        }
        if (col.getScale() != null) {
            column.scale(col.getScale());
        }
        return column;
    }

    /**
     * 分支生成结果：SELECT 文本与各输出列的表达式类型族（与输出列清单顺序一一对应）
     *
     * @param sql      该分支的 SELECT 文本
     * @param families 各输出列的表达式族
     */
    private record BranchSelect(String sql, List<ViewFamily> families) {
    }

    /**
     * UNION ALL 类型族：同族才能跨分支比较。布尔并入数值族——多数库物理上是
     * number(1)/tinyint(1)/bit/smallint，单列一族会对存量 tinyint(1)→INTEGER 配置产生误报。
     */
    private enum ViewFamily {
        /**
         * 数值族（ID/整型/小数/布尔）
         */
        NUMERIC("数值"),
        /**
         * 字符串族（定长字符串/大文本）
         */
        STRING("字符串"),
        /**
         * 时间族（日期/时间/日期时间）
         */
        TEMPORAL("时间");

        /**
         * 面向配置者的族名
         */
        private final String label;

        ViewFamily(String label) {
            this.label = label;
        }

        /**
         * 获取族名
         *
         * @return 族名
         */
        String label() {
            return label;
        }

        /**
         * 语义列类型归族
         *
         * @param kind 语义列类型
         * @return 所属族
         */
        static ViewFamily of(DynamicColumnKind kind) {
            return switch (kind) {
                case ID, INT, DECIMAL, BOOLEAN -> NUMERIC;
                case DATE, TIME, DATETIME -> TEMPORAL;
                default -> STRING;
            };
        }
    }

    /**
     * 源表列清单索引（键为列名小写，条件/映射按忽略大小写命中）
     *
     * @param columns 源表列元数据清单
     * @return 列名小写 → 列元数据
     */
    private static Map<String, PhysicalTableColumn> indexColumns(List<PhysicalTableColumn> columns) {
        var byName = new HashMap<String, PhysicalTableColumn>();
        for (var col : columns) {
            byName.put(col.name().toLowerCase(Locale.ROOT), col);
        }
        return byName;
    }
}
