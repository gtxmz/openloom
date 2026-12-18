package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.Props;
import com.openloom.dataflow.engine.node.builtin.TableRefs;
import com.openloom.dataflow.engine.node.builtin.DbWriteSqlBuilder;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import com.openloom.core.dataflow.engine.DbReadSqlBuilder;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.sql.*;
import java.util.*;

/**
 * 数据库输出节点：INSERT / UPDATE_BY_KEY / UPSERT / DELETE_BY_KEY。
 * <p>安全线：目标表与列必须通过元数据白名单校验（表名受标识符正则约束）、值全部参数化绑定、平台业务数据表禁止写入；
 * 试运行时只渲染校验不执行。</p>
 *
 * @since 0.0.1
 */
@Slf4j
@Component
public class DbWriteNode implements NodeHandler {
    /**
     * 默认批量大小
     */
    private static final int DEFAULT_BATCH_SIZE = 500;
    /**
     * 写入语句超时（秒）：目标表被长时间锁住时按批次失败退出，避免运行线程无限阻塞
     */
    private static final int DEFAULT_STATEMENT_TIMEOUT_SECONDS = 60;

    /**
     * 设置语句执行超时（驱动不支持时忽略，由连接池与运行级超时兜底）
     *
     * @param statement 语句
     * @throws SQLException 设置失败时（不影响写入语义，调用方按超时不可用处理）
     */
    private static void applyStatementTimeout(Statement statement) {
        try {
            statement.setQueryTimeout(DEFAULT_STATEMENT_TIMEOUT_SECONDS);
        } catch (SQLException e) {
            log.warn("写入语句超时设置失败（该驱动可能不支持），由连接池与运行级超时兜底: {}", e.getMessage());
        }
    }

    @Override
    public String type() {
        return "builtin:dbWrite";
    }

    @Override
    public String displayName() {
        return "数据库输出";
    }

    @Override
    public String group() {
        return "write";
    }

    @Override
    public String description() {
        return "按元数据白名单向数据库写入数据（INSERT/UPDATE_BY_KEY/UPSERT/DELETE_BY_KEY，参数化绑定）";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 0;
    }

    @Override
    public String writeMutexKey(Map<String, Object> properties) {
        Map<String, Object> props = properties == null ? Map.of() : properties;
        String dsRef = String.valueOf(props.getOrDefault("dsRef", "")).trim();
        String table = TableRefs.qualifiedName(TableRefs.ofForWrite(props)).trim().toLowerCase(Locale.ROOT);
        if (table.isEmpty()) {
            return null;
        }
        return "db|" + dsRef + "|" + table;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("dsRef", "数据源", "ds-ref", true, List.of(), null, "默认数据源", "流定义中固化的数据源"),
                PropertyField.select("tableMode", "目标表模式", List.of(
                        new PropertyField.PropertyOption(TableRefs.MODE_EXISTING, "已存在表"),
                        new PropertyField.PropertyOption(TableRefs.MODE_CREATE, "自动建表")), TableRefs.MODE_EXISTING),
                new PropertyField("table", "目标表", "table", true, List.of(), null, "t_order",
                        "必须存在于数据源元数据中；平台业务数据表禁止写入；保存时固化列结构，表结构变更后需重新保存发布")
                        .withVisibleWhen("tableMode == 'EXISTING'"),
                new PropertyField("targetSchema", "模式/命名空间", "string", false, List.of(), null, null,
                        "可空；自动建表与「更新目标表」仅支持连接默认模式")
                        .withVisibleWhen("tableMode == 'CREATE'"),
                new PropertyField("targetTable", "新表名", "string", true, List.of(), null, "t_order_new",
                        "不存在时自动建表；已存在则按已存在表校验列")
                        .withVisibleWhen("tableMode == 'CREATE'")
                        .withRule(FieldRule.pattern(TableRefs.IDENTIFIER_PATTERN,
                                "表名只能由字母、数字、下划线组成，且不能以数字开头")),
                new PropertyField("tableComment", "表描述", "string", false, List.of(), null, "订单归档表",
                        "自动建表时写入的表注释；目标表已存在时不修改")
                        .withVisibleWhen("tableMode == 'CREATE'"),
                PropertyField.select("mode", "写入模式", List.of(
                        new PropertyField.PropertyOption("INSERT", "新增"),
                        new PropertyField.PropertyOption("UPDATE_BY_KEY", "按键更新"),
                        new PropertyField.PropertyOption("UPSERT", "按键存在更新否则新增"),
                        new PropertyField.PropertyOption("DELETE_BY_KEY", "按键删除")), "INSERT"),
                new PropertyField("keyColumns", "主键列", "column-list", true, List.of(), null, null,
                        "UPDATE/UPSERT/DELETE 必填，值为对应目标表列名")
                        .withVisibleWhen("mode != 'INSERT'")
                        .withColumnSource("mapping:columnMappings,input:0"),
                new PropertyField("columnMappings", "列映射", "db-column-mapping", false, List.of(), null,
                        "[{\"source\":\"orderNo\",\"target\":\"order_no\"}]",
                        "输入列 → 目标列；为空按同名列写入（删除模式只用主键列）")
                        .withColumnSource("input:0")
                        .withItemFields(List.of(
                                new PropertyField("source", "来源列", "string", true, List.of(), null, null,
                                        "上游输入列，按列名关联"),
                                new PropertyField("target", "目标列", "string", true, List.of(), null, null,
                                        "目标表列名；自动建表时按此名建列"),
                                new PropertyField("comment", "注释", "string", false, List.of(), null, "可选",
                                        "自动建表/补列时作为列注释"),
                                new PropertyField("primaryKey", "主键", "boolean", false, List.of(), false, null,
                                        "仅自动建表时生效"),
                                new PropertyField("notNull", "非空", "boolean", false, List.of(), false, null,
                                        "仅自动建表时生效；主键列隐含非空")))
                        .withRules(List.of(
                                FieldRule.itemsRequired("source", "存在未选择来源列的列映射"),
                                FieldRule.itemsRequired("target", "存在未设置目标列的列映射"))),
                PropertyField.number("batchSize", "批量大小", DEFAULT_BATCH_SIZE),
                new PropertyField("commitRows", "分段提交行数", "number", false, List.of(), null, null,
                        "为空时使用参数配置「数据流写节点分段提交行数」；0 表示本节点整条流一次提交（不分段）；"
                                + "大于 0 时每写入该行数提交一次事务，失败时已提交分段不回滚")
                        .withRule(FieldRule.min(0, "分段提交行数不能小于0"))
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception {
        String dsRef = ctx.str("dsRef").trim();
        TableRefs.TableRef tableRef = TableRefs.ofForWrite(ctx.properties());
        AssertUtils.isFalse(tableRef.empty(), "数据库输出节点未选择目标表");
        AssertUtils.isTrue(TableRefs.validIdentifier(tableRef.table()),
                "目标表名不合法: " + tableRef.table());
        if (tableRef.schema() != null) {
            AssertUtils.isTrue(TableRefs.validIdentifier(tableRef.schema()),
                    "模式名不合法: " + tableRef.schema());
        }
        DbWriteDdlHelper.assertNotPlatformBizWrite(tableRef.table());
        boolean createMode = TableRefs.MODE_CREATE.equalsIgnoreCase(String.valueOf(
                ctx.properties().getOrDefault("tableMode", TableRefs.MODE_EXISTING)).trim());
        String table = TableRefs.qualifiedName(tableRef);
        String mode = ctx.str("mode").isBlank() ? "INSERT" : ctx.str("mode").toUpperCase(Locale.ROOT);
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> inputColumns = upstream.columns();
        List<String> keyColumns = Props.stringList(ctx.properties().get("keyColumns"));
        List<Map<String, Object>> columnMappings = Props.objectList(ctx.properties().get("columnMappings"));
        int batchSize = Math.max(1, ctx.intOf("batchSize", ctx.limits().writeBatchSize()));
        if (createMode && !DynamicTableFacade.exists(entityQuery(dsRef), table)) {
            AssertUtils.isTrue(tableRef.schema() == null,
                    "自动建表暂仅支持连接默认模式，请将「模式/命名空间」留空");
            DdlPlan plan = buildDdlPlan(ctx, inputColumns, columnMappings);
            String tableComment = ctx.str("tableComment").trim();
            if (ctx.dryRun()) {
                ctx.log("试运行：将自动建表 " + table + "，列：" + plan.describe()
                        + (tableComment.isEmpty() ? "" : "，表描述：" + tableComment));
                ctx.reportRows(countRows(upstream), 0);
                return new DataSet[0];
            }
            createTargetTable(ctx, dsRef, table, tableComment, plan);
            ctx.log("已自动建表: " + table);
        }
        Connection connection = ctx.dataSource(dsRef).getConnection();
        try {
            Map<String, String> metadata = createMode
                    ? metadataColumns(connection, table) : targetColumnsOf(ctx, table);
            // 目标列解析：映射为空按同名
            LinkedHashMap<String, Integer> targetToSource = new LinkedHashMap<>();
            if (columnMappings.isEmpty()) {
                for (int i = 0; i < inputColumns.size(); i++) {
                    targetToSource.put(actualColumn(metadata, inputColumns.get(i).name(), createMode), i);
                }
            } else {
                for (Map<String, Object> mapping : columnMappings) {
                    String source = String.valueOf(mapping.get("source"));
                    String target = String.valueOf(mapping.get("target"));
                    Integer index = indexOf(inputColumns, source);
                    if (index == null) {
                        throw new BusinessException("数据库输出节点映射源列不存在: " + source);
                    }
                    targetToSource.put(actualColumn(metadata, target, createMode), index);
                }
            }
            List<String> keyTargets = new ArrayList<>();
            for (String key : keyColumns) {
                keyTargets.add(actualColumn(metadata, key, createMode));
            }
            String sql = DbWriteSqlBuilder.build(DbReadSqlBuilder.dialectOf(dsRef), tableRef.schema(),
                    tableRef.table(), mode, targetToSource, keyTargets);
            ctx.log("写入SQL: " + sql);
            if (ctx.dryRun()) {
                ctx.reportRows(countRows(upstream), 0);
                return new DataSet[0];
            }
            connection.setAutoCommit(false);
            long written;
            try {
                written = execute(connection, sql, mode, targetToSource, keyTargets, upstream, batchSize,
                        commitRowsOf(ctx), ctx);
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
            ctx.reportRows(written, written);
            return new DataSet[0];
        } finally {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // 归还连接失败不影响结果
            }
        }
    }

    /**
     * 自动建表的列计划（列定义与后置主键列，避免多列主键内联进 CREATE TABLE 导致方言报错）
     *
     * @param columns          列定义（不含主键内联）
     * @param primaryKeyColumns 主键列名
     */
    private record DdlPlan(List<DynamicColumn> columns, List<String> primaryKeyColumns) {

        /**
         * 建表计划摘要（日志用）
         *
         * @return 摘要文本
         */
        String describe() {
            return columns.stream().map(column -> column.getName() + "(" + column.getKind() + ")").toList()
                    + (primaryKeyColumns.isEmpty() ? "" : "，主键：" + primaryKeyColumns);
        }
    }

    /**
     * 构建自动建表的列计划（列类型按上游列语义类型映射，AUTO 兜底字符串）
     * <p>唯一上游选表读取时继承其列结构（类型/长度/精度/非空/注释/主键）：无映射按同名列继承全部结构，
     * 有映射时类型取映射源列、结构从同名继承；映射项显式提供 primaryKey/notNull/comment 覆盖继承值。</p>
     *
     * @param ctx            节点上下文（读取继承属性）
     * @param inputColumns   上游输入列
     * @param columnMappings 列映射（空则按上游列同名建列）
     * @return 列计划
     */
    private DdlPlan buildDdlPlan(NodeContext ctx, List<ColumnSchema> inputColumns,
                                 List<Map<String, Object>> columnMappings) {
        Map<String, Map<String, Object>> inherited = inheritedColumns(ctx);
        List<DynamicColumn> columns = new ArrayList<>();
        List<String> primaryKeyColumns = new ArrayList<>();
        if (columnMappings.isEmpty()) {
            for (ColumnSchema column : inputColumns) {
                AssertUtils.isTrue(TableRefs.validIdentifier(column.name()),
                        "上游列名不合法，无法自动建表: " + column.name());
                Map<String, Object> source = inherited.get(column.name().toLowerCase(Locale.ROOT));
                DynamicColumn definition;
                if (source == null) {
                    definition = DbWriteDdlHelper.column(column.name(), column.kind(), false, null, null, null);
                } else {
                    definition = DbWriteDdlHelper.column(column.name(), textOrNull(source.get("kind")),
                            boolOf(source.get("notNull")), intOf(source.get("length")),
                            intOf(source.get("scale")), textOrNull(source.get("comment")));
                }
                columns.add(definition);
                if (source != null && boolOf(source.get("primaryKey"))) {
                    primaryKeyColumns.add(column.name());
                }
            }
        } else {
            Set<String> targets = new HashSet<>();
            for (Map<String, Object> mapping : columnMappings) {
                String source = String.valueOf(mapping.get("source"));
                String target = String.valueOf(mapping.get("target"));
                Integer index = indexOf(inputColumns, source);
                if (index == null) {
                    throw new BusinessException("数据库输出节点映射源列不存在: " + source);
                }
                AssertUtils.isTrue(TableRefs.validIdentifier(target), "目标列名不合法: " + target);
                AssertUtils.isTrue(targets.add(target.toLowerCase(Locale.ROOT)),
                        "目标列[" + target + "]在列映射中重复定义");
                Map<String, Object> inheritedColumn = inherited.get(target.toLowerCase(Locale.ROOT));
                boolean primaryKey = mapping.containsKey("primaryKey")
                        ? Boolean.parseBoolean(String.valueOf(mapping.get("primaryKey")))
                        : inheritedColumn != null && boolOf(inheritedColumn.get("primaryKey"));
                boolean notNull = mapping.containsKey("notNull")
                        ? Boolean.parseBoolean(String.valueOf(mapping.get("notNull")))
                        : inheritedColumn != null && boolOf(inheritedColumn.get("notNull"));
                notNull = notNull || primaryKey;
                String comment = mapping.containsKey("comment")
                        ? textOrNull(mapping.get("comment"))
                        : inheritedColumn == null ? null : textOrNull(inheritedColumn.get("comment"));
                columns.add(DbWriteDdlHelper.column(target, inputColumns.get(index).kind(), notNull,
                        inheritedColumn == null ? null : intOf(inheritedColumn.get("length")),
                        inheritedColumn == null ? null : intOf(inheritedColumn.get("scale")), comment));
                if (primaryKey) {
                    primaryKeyColumns.add(target);
                }
            }
        }
        AssertUtils.isFalse(columns.isEmpty(), "自动建表缺少列定义（上游无列或列映射为空）");
        return new DdlPlan(columns, primaryKeyColumns);
    }

    /**
     * 继承列结构（键为小写列名，同名忽略大小写）
     *
     * @param ctx 节点上下文
     * @return 列名（小写）→ 继承列定义
     */
    private Map<String, Map<String, Object>> inheritedColumns(NodeContext ctx) {
        var byName = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> column : Props.objectList(
                ctx.properties().get(DfTableColumnsEnricher.PROP_CREATE_COLUMNS))) {
            String name = textOrNull(column.get("name"));
            if (name != null) {
                byName.putIfAbsent(name.toLowerCase(Locale.ROOT), column);
            }
        }
        return byName;
    }

    /**
     * 继承索引转建表索引（索引列必须全部存在于目标列，否则跳过并告警；名称加表名前缀、截断并去重）
     *
     * @param ctx     节点上下文
     * @param table   目标表名
     * @param columns 目标列定义
     * @return 索引定义
     */
    private List<DynamicIndex> buildIndexes(NodeContext ctx, String table, List<DynamicColumn> columns) {
        var rawIndexes = Props.objectList(ctx.properties().get(DfTableColumnsEnricher.PROP_CREATE_INDEXES));
        if (rawIndexes.isEmpty()) {
            return List.of();
        }
        var targetColumns = new HashSet<String>();
        for (DynamicColumn column : columns) {
            targetColumns.add(column.getName().toLowerCase(Locale.ROOT));
        }
        var usedNames = new HashSet<String>();
        var indexes = new ArrayList<DynamicIndex>();
        for (Map<String, Object> raw : rawIndexes) {
            List<String> rawColumns = Props.stringList(raw.get("columns"));
            List<String> indexColumns = new ArrayList<>();
            boolean missing = false;
            for (String column : rawColumns) {
                if (!targetColumns.contains(column.toLowerCase(Locale.ROOT))) {
                    missing = true;
                    break;
                }
                indexColumns.add(column);
            }
            if (indexColumns.isEmpty() || missing) {
                ctx.log("目标表未包含索引[" + raw.get("name") + "]的全部列，已跳过创建：" + rawColumns);
                continue;
            }
            indexes.add(DynamicIndex.of(uniqueIndexName(table, raw.get("name"), usedNames),
                    boolOf(raw.get("unique")), indexColumns));
        }
        return indexes;
    }

    /**
     * 生成唯一索引名（表名前缀 + 源索引名，截断 63 字符，重名追加序号）
     *
     * @param table   目标表名
     * @param rawName 源索引名
     * @param used    已占用索引名（小写，原地累积）
     * @return 索引名
     */
    private String uniqueIndexName(String table, Object rawName, Set<String> used) {
        String base = sanitizeIdentifier(table + "_" + (rawName == null ? "idx" : rawName));
        String name = truncate(base);
        int seq = 2;
        while (!used.add(name.toLowerCase(Locale.ROOT))) {
            name = truncate(base + "_" + seq);
            seq++;
        }
        return name;
    }

    /**
     * 清洗标识符（非法字符替换为下划线，数字开头补前缀）
     *
     * @param raw 原始文本
     * @return 合法标识符
     */
    private static String sanitizeIdentifier(String raw) {
        var sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '_' ? c : '_');
        }
        String text = sb.toString();
        if (text.isEmpty()) {
            return "idx";
        }
        return Character.isLetter(text.charAt(0)) ? text : "idx_" + text;
    }

    /**
     * 截断索引名（多数数据库标识符上限 63）
     *
     * @param name 索引名
     * @return 截断后的名称
     */
    private static String truncate(String name) {
        return name.length() > 63 ? name.substring(0, 63) : name;
    }

    /**
     * 配置值转布尔（Boolean 或文本）
     *
     * @param value 配置值
     * @return 布尔值
     */
    private static boolean boolOf(Object value) {
        return value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
    }

    /**
     * 配置值转整数（数字或文本，无法解析返回 null）
     *
     * @param value 配置值
     * @return 整数或 null
     */
    private static Integer intOf(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 配置值转去空白文本（空白返回 null）
     *
     * @param value 配置值
     * @return 文本或 null
     */
    private static String textOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * 执行建表、继承索引与后置主键（DDL 隐式提交；索引失败只告警不回滚；方言不支持在线补主键时仅记录日志）
     *
     * @param ctx          节点上下文
     * @param dsRef        数据源
     * @param table        目标表
     * @param tableComment 表描述（空串=不写表注释）
     * @param plan         列计划
     */
    private void createTargetTable(NodeContext ctx, String dsRef, String table, String tableComment, DdlPlan plan) {
        var db = entityQuery(dsRef);
        var indexes = buildIndexes(ctx, table, plan.columns());
        for (String hint : DynamicTableFacade.createTable(db, table,
                tableComment.isEmpty() ? null : tableComment, plan.columns(), indexes)) {
            ctx.log(hint);
        }
        if (plan.primaryKeyColumns().isEmpty()) {
            return;
        }
        String pkSql = DbReadSqlBuilder.dialectOf(dsRef).addPrimaryKeySql(table, plan.primaryKeyColumns());
        if (pkSql == null) {
            ctx.log("当前数据库方言不支持建表后补建主键，已建表但未创建主键：" + plan.primaryKeyColumns());
            return;
        }
        DynamicTableFacade.executeDdl(db, pkSql);
    }

    /**
     * 数据源实体查询（空数据源名走默认数据源）
     *
     * @param dsRef 数据源名
     * @return 实体查询
     */
    private static com.easy.query.api.proxy.client.EasyEntityQuery entityQuery(String dsRef) {
        return dsRef == null || dsRef.isBlank()
                ? DbUtils.getEasyEntityQuery() : DbUtils.getEasyEntityQuery(dsRef);
    }

    /**
     * 统计输入行数（试运行分支消耗输入）
     *
     * @param upstream 输入数据
     * @return 行数
     */
    private long countRows(DataSet upstream) {
        long rows = 0;
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        while (iterator.hasNext()) {
            iterator.next();
            rows++;
        }
        return rows;
    }

    /**
     * 分段提交行数：节点属性优先，未配置（空）时取全局参数
     *
     * @param ctx 节点上下文
     * @return 行数阈值（非正数=整条流一次提交）
     */
    private long commitRowsOf(NodeContext ctx) {
        int nodeCommitRows = ctx.intOf("commitRows", -1);
        return nodeCommitRows >= 0 ? nodeCommitRows : ctx.writeCommitRows();
    }

    /**
     * 执行写入（分批）
     *
     * @param connection      连接
     * @param sql             渲染后的语句
     * @param mode            写入模式
     * @param targetToSource  目标列 → 输入列下标
     * @param keyTargets      主键目标列
     * @param upstream        输入数据
     * @param batchSize       批量大小
     * @param ctx             节点上下文
     * @param commitRows      分段提交行数（非正数=整条流一次提交）
     * @return 实际写入行数
     * @throws SQLException 执行失败时
     */
    private long execute(Connection connection, String sql, String mode,
                         LinkedHashMap<String, Integer> targetToSource, List<String> keyTargets,
                         DataSet upstream, int batchSize, long commitRows, NodeContext ctx) throws SQLException {
        if ("UPSERT".equals(mode)) {
            if (targetToSource.isEmpty()) {
                throw new BusinessException("数据库输出节点 UPSERT 模式未配置列映射");
            }
            return executeUpsert(connection, sql, targetToSource, keyTargets, upstream, batchSize, commitRows, ctx);
        }
        PreparedStatement statement = connection.prepareStatement(sql);
        applyStatementTimeout(statement);
        long written = 0;
        long sinceCommit = 0;
        long committed = 0;
        try (DataSet ignored = upstream) {
            Iterator<Row> iterator = BatchIterators.toRows(upstream);
            int pending = 0;
            while (iterator.hasNext()) {
                Row row = iterator.next();
                if (ctx.isCanceled()) {
                    throw new BusinessException("写入被取消");
                }
                bindRow(statement, mode, targetToSource, keyTargets, row);
                statement.addBatch();
                pending++;
                if (pending >= batchSize) {
                    written += flushBatch(statement);
                    sinceCommit += pending;
                    pending = 0;
                    if (commitRows > 0 && sinceCommit >= commitRows) {
                        connection.commit();
                        committed += sinceCommit;
                        ctx.log("写入分段提交：已提交 " + committed + " 行");
                        sinceCommit = 0;
                    }
                }
            }
            if (pending > 0) {
                written += flushBatch(statement);
                sinceCommit += pending;
            }
        } catch (SQLException | RuntimeException e) {
            if (committed > 0) {
                ctx.log("写入失败：已分段提交 " + committed + " 行不会回滚，当前未提交段将回滚");
            }
            throw e;
        } finally {
            try {
                statement.close();
            } catch (SQLException ignored) {
                // 关闭失败不影响结果
            }
        }
        return written;
    }

    /**
     * 批量执行当前批次并汇总影响行数（驱动返回 SUCCESS_NO_INFO 时按 1 行计）
     *
     * @param statement 语句
     * @return 影响行数
     * @throws SQLException 执行失败时
     */
    private long flushBatch(PreparedStatement statement) throws SQLException {
        long written = 0;
        for (int count : statement.executeBatch()) {
            if (count == Statement.EXECUTE_FAILED) {
                throw new SQLException("批量执行失败：驱动报告某行执行失败");
            }
            written += count == Statement.SUCCESS_NO_INFO ? 1 : Math.max(count, 0);
        }
        return written;
    }

    /**
     * UPSERT 批量写入：复用 UPDATE/INSERT 两个预编译语句，批量更新后对未命中行批量新增（两段式，P0 非原子）
     *
     * @param connection     连接
     * @param upsertSql      语句模板（以换行分隔 UPDATE 段 / INSERT 段）
     * @param targetToSource 目标列 → 输入列下标
     * @param keyTargets     主键目标列
     * @param upstream       输入数据
     * @param batchSize      批量大小
     * @param commitRows     分段提交行数（非正数=整条流一次提交）
     * @param ctx            节点上下文
     * @return 实际写入行数
     * @throws SQLException 执行失败时
     */
    private long executeUpsert(Connection connection, String upsertSql,
                               LinkedHashMap<String, Integer> targetToSource, List<String> keyTargets,
                               DataSet upstream, int batchSize, long commitRows, NodeContext ctx) throws SQLException {
        String[] parts = upsertSql.split("\n", 2);
        PreparedStatement update = connection.prepareStatement(parts[0]);
        PreparedStatement insert = connection.prepareStatement(parts[1]);
        applyStatementTimeout(update);
        applyStatementTimeout(insert);
        long written = 0;
        long sinceCommit = 0;
        long committed = 0;
        try (DataSet ignored = upstream) {
            List<Row> batchRows = new ArrayList<>(batchSize);
            Iterator<Row> iterator = BatchIterators.toRows(upstream);
            while (iterator.hasNext()) {
                Row row = iterator.next();
                if (ctx.isCanceled()) {
                    throw new BusinessException("写入被取消");
                }
                bindRow(update, "UPDATE_BY_KEY", targetToSource, keyTargets, row);
                update.addBatch();
                batchRows.add(row);
                if (batchRows.size() >= batchSize) {
                    written += flushUpsert(update, insert, targetToSource, keyTargets, batchRows);
                    sinceCommit += batchRows.size();
                    batchRows.clear();
                    if (commitRows > 0 && sinceCommit >= commitRows) {
                        connection.commit();
                        committed += sinceCommit;
                        ctx.log("写入分段提交：已提交 " + committed + " 行");
                        sinceCommit = 0;
                    }
                }
            }
            if (!batchRows.isEmpty()) {
                written += flushUpsert(update, insert, targetToSource, keyTargets, batchRows);
                sinceCommit += batchRows.size();
            }
        } catch (SQLException | RuntimeException e) {
            if (committed > 0) {
                ctx.log("写入失败：已分段提交 " + committed + " 行不会回滚，当前未提交段将回滚");
            }
            throw e;
        } finally {
            closeQuietly(update);
            closeQuietly(insert);
        }
        return written;
    }

    /**
     * 批量 UPSERT 一批：批量更新后按返回计数识别未命中行再批量新增；
     * 驱动返回 SUCCESS_NO_INFO（无法回报单行计数，如 MySQL 重写批量）时该行退回逐行判定（语句复用）
     *
     * @param update         更新语句（复用）
     * @param insert         新增语句（复用）
     * @param targetToSource 目标列 → 输入列下标
     * @param keyTargets     主键目标列
     * @param rows           本批行
     * @return 实际写入行数
     * @throws SQLException 执行失败时
     */
    private long flushUpsert(PreparedStatement update, PreparedStatement insert,
                             LinkedHashMap<String, Integer> targetToSource, List<String> keyTargets,
                             List<Row> rows) throws SQLException {
        int[] counts = update.executeBatch();
        List<Row> misses = new ArrayList<>();
        long written = 0;
        for (int i = 0; i < counts.length; i++) {
            int count = counts[i];
            if (count == Statement.EXECUTE_FAILED) {
                throw new SQLException("批量更新执行失败：驱动报告第 " + (i + 1) + " 行失败");
            }
            if (count == Statement.SUCCESS_NO_INFO) {
                Row row = rows.get(i);
                bindRow(update, "UPDATE_BY_KEY", targetToSource, keyTargets, row);
                if (update.executeUpdate() > 0) {
                    written++;
                } else {
                    misses.add(row);
                }
            } else if (count > 0) {
                written++;
            } else {
                misses.add(rows.get(i));
            }
        }
        if (!misses.isEmpty()) {
            for (Row row : misses) {
                bindRow(insert, "INSERT", targetToSource, keyTargets, row);
                insert.addBatch();
            }
            for (int count : insert.executeBatch()) {
                if (count == Statement.EXECUTE_FAILED) {
                    throw new SQLException("批量新增执行失败：驱动报告某行失败");
                }
                written += count == Statement.SUCCESS_NO_INFO ? 1 : Math.max(count, 0);
            }
        }
        return written;
    }

    /**
     * 静默关闭语句
     *
     * @param statement 语句
     */
    private static void closeQuietly(PreparedStatement statement) {
        try {
            statement.close();
        } catch (SQLException ignored) {
            // 关闭失败不影响结果
        }
    }

    /**
     * 绑定单行参数
     *
     * @param statement      语句
     * @param mode           写入模式
     * @param targetToSource 目标列 → 输入列下标
     * @param keyTargets     主键目标列
     * @param row            行
     * @throws SQLException 绑定失败时
     */
    private void bindRow(PreparedStatement statement, String mode,
                         LinkedHashMap<String, Integer> targetToSource, List<String> keyTargets, Row row) throws SQLException {
        int index = 1;
        if ("DELETE_BY_KEY".equals(mode)) {
            for (String key : keyTargets) {
                index = bindValue(statement, index, row.get(targetToSource.get(key)));
            }
            return;
        }
        if ("UPDATE_BY_KEY".equals(mode)) {
            for (Map.Entry<String, Integer> entry : targetToSource.entrySet()) {
                if (keyTargets.contains(entry.getKey())) {
                    continue;
                }
                index = bindValue(statement, index, row.get(entry.getValue()));
            }
            for (String key : keyTargets) {
                index = bindValue(statement, index, row.get(targetToSource.get(key)));
            }
            return;
        }
        for (Map.Entry<String, Integer> entry : targetToSource.entrySet()) {
            index = bindValue(statement, index, row.get(entry.getValue()));
        }
    }

    /**
     * 绑定单个值
     *
     * @param statement 语句
     * @param index     参数下标
     * @param value     值
     * @return 下一个下标
     * @throws SQLException 绑定失败时
     */
    private int bindValue(PreparedStatement statement, int index, Object value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.NULL);
        } else {
            statement.setObject(index, value);
        }
        return index + 1;
    }

    /**
     * 目标表列映射（设计态固化的列结构快照：小写列名 → 实际列名），已存在表模式运行时零元数据查询
     *
     * @param ctx   节点上下文
     * @param table 目标表限定名
     * @return 列映射
     * @throws BusinessException 快照缺失时抛出（提示在设计器中重新保存发布）
     */
    private Map<String, String> targetColumnsOf(NodeContext ctx, String table) {
        List<String> snapshot = Props.stringList(ctx.properties().get(DfTableColumnsEnricher.PROP_TABLE_COLUMNS));
        AssertUtils.isFalse(snapshot.isEmpty(),
                "目标表[" + table + "]缺少列结构快照，请在数据处理流设计器中重新选择目标表并保存后发布");
        Map<String, String> columns = new LinkedHashMap<>();
        for (String column : snapshot) {
            columns.putIfAbsent(column.toLowerCase(Locale.ROOT), column);
        }
        return columns;
    }

    /**
     * 读取表元数据列（大小写不敏感映射：小写列名 → 实际列名）
     *
     * @param connection 连接
     * @param table      表名（可带 schema.）
     * @return 列映射，表不存在或无权访问时为空
     * @throws SQLException 元数据读取失败时
     */
    private Map<String, String> metadataColumns(Connection connection, String table) throws SQLException {        String schema = null;
        String name = table;
        int dot = table.indexOf('.');
        if (dot > 0) {
            schema = table.substring(0, dot);
            name = table.substring(dot + 1);
        }
        DatabaseMetaData metaData = connection.getMetaData();
        Map<String, String> columns = new LinkedHashMap<>();
        try (ResultSet resultSet = metaData.getColumns(connection.getCatalog(), schema, name, "%")) {
            while (resultSet.next()) {
                String column = resultSet.getString("COLUMN_NAME");
                columns.put(column.toLowerCase(Locale.ROOT), column);
            }
        }
        AssertUtils.isFalse(columns.isEmpty(), "目标表[" + table + "]不存在或无权访问表结构，拒绝写入");
        return columns;
    }

    /**
     * 校准为元数据中的实际列名（大小写不敏感）
     *
     * @param metadata   元数据列映射
     * @param column     配置列名
     * @param createMode 是否自动建表模式（缺列时提示更新目标表）
     * @return 实际列名
     */
    private String actualColumn(Map<String, String> metadata, String column, boolean createMode) {
        String actual = metadata.get(column.toLowerCase(Locale.ROOT));
        if (actual == null) {
            if (createMode) {
                throw new BusinessException("目标表缺少列[" + column + "]，请使用「更新目标表」补列后再运行");
            }
            throw new BusinessException("目标表不存在列[" + column + "]，拒绝写入");
        }
        return actual;
    }

    /**
     * 输入列查找
     *
     * @param columns 输入列结构
     * @param name    列名
     * @return 下标，不存在为 null
     */
    private Integer indexOf(List<ColumnSchema> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        return null;
    }
}
