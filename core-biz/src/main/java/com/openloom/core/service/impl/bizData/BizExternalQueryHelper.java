package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataFilterOp;
import com.openloom.core.domain.bizData.BizDataOrder;
import com.openloom.core.domain.bizData.BizFieldValueConverter;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizQuery.BizExtSourceDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.query.BizPageResult;
import com.openloom.core.service.bizData.IBizExtSourceService;
import com.openloom.core.service.dydatasource.IDynamicDataSourceService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import javax.sql.DataSource;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 外部只读模型取数器：把模型字段映射为外部表/视图列，直接走动态数据源连接池的 PreparedStatement 取数。
 *
 * <p>硬约束：</p>
 * <ul>
 *   <li>表名/视图名/列名一律先过标识符白名单 {@code ^[A-Za-z][A-Za-z0-9_$]{0,63}$}，再按方言加引用；</li>
 *   <li>所有值（筛选值、租户ID、分页偏移）全部参数化，禁止拼接；</li>
 *   <li>只查询有 extColumn 映射的字段（主键 id 缺省映射同名列），未映射字段不参与 SELECT/过滤/排序；</li>
 *   <li>结果行恒含 id：数值型主键归一为 Long，非数值主键保留原文（详情按数值ID定位的限制见交付说明）；</li>
 *   <li>租户列配置后，所有读取恒定追加 {@code 租户列 = 当前租户ID}，与业务是否跨公司无关；</li>
 *   <li>分页按方言分支：MySQL/PG 族/H2/SQLite/DuckDB/ClickHouse/TDengine 用 LIMIT ? OFFSET ?，
 *       SQL Server/DB2/SQL92 用 OFFSET ? ROWS FETCH NEXT ? ROWS ONLY（要求 ORDER BY，本类始终带排序），
 *       Oracle/达梦用 rownum 双层包装（{@code row_limiting_clause} 是 Oracle 12c 才有的语法，11g 不支持）。</li>
 * </ul>
 */
@Component
@Slf4j
public class BizExternalQueryHelper {
    /**
     * 主键逻辑键（行恒含此键）
     */
    private static final String ID_KEY = "id";
    /**
     * 文本类字段类型：仅这两类参与关键字 OR-LIKE
     */
    private static final String LONG_TEXT_TYPE = "LONG_TEXT";
    /**
     * SQL 标识符白名单
     */
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_$]{0,63}$");
    /**
     * 外部取数查询超时（秒）：外部库不可控，必须有上限，避免拖垮平台线程
     */
    private static final int QUERY_TIMEOUT_SECONDS = 30;
    /**
     * 导出流式取数的查询超时（秒）：游标可能长时间持有，30 秒会掐断正常导出，放宽到 10 分钟
     */
    private static final int STREAM_QUERY_TIMEOUT_SECONDS = 600;

    @Inject
    private IBizExtSourceService bizExtSourceService;
    @Inject
    private IDynamicDataSourceService dynamicDataSourceService;

    /**
     * 外部模型分页查询（先 count 再取当页；总数语义为精确）
     *
     * @param model    数据模型
     * @param fields   模型字段行（提供字段类型与 extColumn 映射）
     * @param filters  筛选条件（仅允许已映射字段）
     * @param orders   排序条件（仅允许已映射字段；空=按主键升序）
     * @param pageNum  页码（从1开始）
     * @param pageSize 每页行数
     * @return 分页结果（行含 id，键为字段 fieldKey）
     */
    public BizPageResult page(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                              @Nullable List<BizDataFilter> filters, @Nullable List<BizDataOrder> orders,
                              int pageNum, int pageSize) {
        var context = context(model, fields);
        var where = where(context, filters, List.of());
        var total = count(context, where);
        //显式分页大小超过硬上限时显式报错，避免静默夹取导致调用方误以为拿到了全量
        AssertUtils.isTrue(pageSize <= BizQueryConstants.HARD_MAX_ROWS,
                "分页大小上限为 " + BizQueryConstants.HARD_MAX_ROWS + " 条，实际 " + pageSize);
        int size = Math.clamp(pageSize, 1, BizQueryConstants.HARD_MAX_ROWS);
        long offset = Math.max(pageNum - 1L, 0L) * size;
        var rows = rows(context, where, orderBy(context, orders), offset, size);
        return new BizPageResult(total, rows, BizQueryConstants.TOTAL_EXACT, List.of(),
                List.of(BizQueryConstants.CAP_FILTER, BizQueryConstants.CAP_SORT, BizQueryConstants.CAP_EXACT_TOTAL));
    }

    /**
     * 外部模型计数（与分页同口径的 where）
     *
     * @param model   数据模型
     * @param fields  模型字段行
     * @param filters 筛选条件
     * @return 命中行数
     */
    public long count(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                      @Nullable List<BizDataFilter> filters) {
        var context = context(model, fields);
        return count(context, where(context, filters, List.of()));
    }

    /**
     * 外部模型取数（偏移/条数由调用方给出；空偏移按0，条数受全局硬上限约束）
     *
     * @param model   数据模型
     * @param fields  模型字段行
     * @param filters 筛选条件
     * @param orders  排序条件
     * @param offset  偏移量
     * @param limit   最大行数
     * @return 数据行
     */
    public List<Map<String, Object>> rows(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                                          @Nullable List<BizDataFilter> filters, @Nullable List<BizDataOrder> orders,
                                          @Nullable Integer offset, @Nullable Integer limit) {
        var context = context(model, fields);
        var where = where(context, filters, List.of());
        long start = offset == null || offset < 0 ? 0L : offset;
        int size = BizDataQueryService.hardLimitedRows(limit);
        var rows = rows(context, where, orderBy(context, orders), start, size);
        BizDataQueryService.assertWithinHardLimit(rows.size(), limit);
        return rows;
    }

    /**
     * 按主键读取单行
     *
     * @param model  数据模型
     * @param fields 模型字段行
     * @param id     主键值
     * @return 数据行；不存在时返回 null
     */
    public Map<String, Object> byId(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields, Long id) {
        var context = context(model, fields);
        var where = where(context, List.of(), List.of());
        var idColumn = context.columns().get(ID_KEY);
        where.and(context.dialect().quote(idColumn.column()) + " = ?", convert(idColumn, id));
        var rows = rows(context, where, orderBy(context, List.of()), 0L, 1);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * 外部模型关键字模糊查询：仅对映射到 TEXT/LONG_TEXT 列的字段做 OR-LIKE，其余字段忽略；
     * 配置了关键字字段但一个文本列都没有时返回空（不能退化成无条件全量）
     *
     * @param model         数据模型
     * @param fields        模型字段行
     * @param keywordFields 关键字字段（fieldKey）
     * @param keyword       关键字
     * @param offset        偏移量
     * @param limit         最大行数
     * @return 数据行
     */
    public List<Map<String, Object>> keywordRows(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                                                @Nullable List<String> keywordFields, String keyword,
                                                @Nullable Integer offset, @Nullable Integer limit) {
        var context = context(model, fields);
        var conditions = keywordConditions(context, keywordFields, keyword);
        if (conditions.isEmpty() && keywordFields != null && !keywordFields.isEmpty()) {
            return List.of();
        }
        var where = where(context, List.of(), conditions);
        long start = offset == null || offset < 0 ? 0L : offset;
        int size = BizDataQueryService.hardLimitedRows(limit);
        var rows = rows(context, where, orderBy(context, List.of()), start, size);
        BizDataQueryService.assertWithinHardLimit(rows.size(), limit);
        return rows;
    }

    /**
     * 外部模型关键字计数（与 {@link #keywordRows} 同口径）
     *
     * @param model         数据模型
     * @param fields        模型字段行
     * @param keywordFields 关键字字段
     * @param keyword       关键字
     * @return 命中行数
     */
    public long keywordCount(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                             @Nullable List<String> keywordFields, String keyword) {
        var context = context(model, fields);
        var conditions = keywordConditions(context, keywordFields, keyword);
        if (conditions.isEmpty() && keywordFields != null && !keywordFields.isEmpty()) {
            return 0L;
        }
        return count(context, where(context, List.of(), conditions));
    }

    /**
     * 外部模型列去重值（下拉选项；上限 500 条，按列值升序保证稳定）
     *
     * @param model  数据模型
     * @param fields 模型字段行
     * @param field  字段 fieldKey（必须已映射外部列）
     * @return 去重去空后的字符串值
     */
    public List<String> searchOptions(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields, String field) {
        var context = context(model, fields);
        var mapped = context.columns().get(field);
        AssertUtils.notNull(mapped, unsupportedField(context, field, "去重查询"));
        //大文本列不能参与 distinct：Oracle 对 LOB 报 ORA-00932，MySQL 对 TEXT 只比较前缀会让去重结果重复
        AssertUtils.isTrue(!LONG_TEXT_TYPE.equals(mapped.type()),
                "字段[" + mapped.label() + "]是大文本类型，不支持去重查询");
        var where = where(context, List.of(), List.of());
        var column = context.dialect().quote(mapped.column());
        var core = "select distinct " + column + " from " + context.objectSql() + where.sql()
                + " order by " + column + " asc";
        var sql = pagedSql(context.dialect(), core, column);
        var params = new ArrayList<>(where.getParams());
        appendPagingParams(context.dialect(), params, 0L, 500);
        return execute(context, sql, params, rs -> {
            var result = new ArrayList<String>(Math.min(500, 16));
            while (rs.next()) {
                var value = rs.getObject(1);
                if (value instanceof Clob clob) {
                    value = DbUtils.clobToString(clob);
                }
                if (value == null) {
                    continue;
                }
                var text = String.valueOf(value).trim();
                if (StringUtils.isNotEmpty(text)) {
                    result.add(text);
                }
            }
            return result.stream().distinct().toList();
        });
    }

    /**
     * 外部模型导出流式取数：单条全量 SELECT（无分页）游标逐批回调。
     * <p>快照策略与模型直查共用 {@link DynamicDatabase#cursorSnapshotStable()}：游标快照不稳定的方言
     * （PG 族/DB2）临时开启可重复读事务，读取结束后立即回滚复位；导出场景查询超时放宽，
     * 避免 30 秒阈值掐断长游标。</p>
     *
     * @param model     数据模型
     * @param fields    模型字段行
     * @param filters   筛选条件
     * @param orders    排序条件
     * @param fetchSize 游标每次获取的行数（须为正数）
     * @param chunkSize 每批回调的行数（须为正数）
     * @param sink      批次消费者（抛异常即中断游标）
     */
    public void streamRows(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                           @Nullable List<BizDataFilter> filters, @Nullable List<BizDataOrder> orders,
                           int fetchSize, int chunkSize, Consumer<List<Map<String, Object>>> sink) {
        AssertUtils.isTrue(fetchSize > 0, "流式取数的fetchSize必须为正数");
        AssertUtils.isTrue(chunkSize > 0, "流式取数的批次行数必须为正数");
        var context = context(model, fields);
        var where = where(context, filters, List.of());
        var sql = "select " + selectList(context) + " from " + context.objectSql() + where.sql()
                + orderBy(context, orders);
        Connection connection = null;
        try {
            connection = context.dataSource().getConnection();
            boolean snapshot = !context.dialect().cursorSnapshotStable();
            if (snapshot) {
                connection.setAutoCommit(false);
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            }
            try (var statement = connection.prepareStatement(sql)) {
                statement.setQueryTimeout(STREAM_QUERY_TIMEOUT_SECONDS);
                statement.setFetchSize(fetchSize);
                bind(statement, where.getParams());
                try (var resultSet = statement.executeQuery()) {
                    var meta = resultSet.getMetaData();
                    var columnCount = meta.getColumnCount();
                    var chunk = new ArrayList<Map<String, Object>>(chunkSize);
                    while (resultSet.next()) {
                        chunk.add(readRow(resultSet, meta, columnCount));
                        if (chunk.size() >= chunkSize) {
                            sink.accept(chunk);
                            chunk = new ArrayList<>(chunkSize);
                        }
                    }
                    if (!chunk.isEmpty()) {
                        sink.accept(chunk);
                    }
                }
            }
        } catch (SQLException e) {
            throw new BusinessException(500, "外部只读模型[" + model.getName() + "]取数失败：" + e.getMessage());
        } finally {
            resetSnapshotConnection(connection);
            closeQuietly(connection);
        }
    }

    /**
     * 复位流式读取临时开启的事务（回滚只读快照并恢复自动提交），避免连接带事务状态回池
     *
     * @param connection 连接，可为 null
     */
    private static void resetSnapshotConnection(@Nullable Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            if (!connection.isClosed() && !connection.getAutoCommit()) {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            log.warn("外部只读模型流式取数结束后复位连接失败：{}", e.getMessage());
        }
    }

    /**
     * 静默关闭连接（释放失败不覆盖业务异常）
     *
     * @param connection 连接，可为 null
     */
    private static void closeQuietly(@Nullable Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            log.warn("外部只读模型流式取数连接关闭失败：{}", e.getMessage());
        }
    }

    /**
     * 构建取数上下文：外部源配置、动态数据源连接池、方言、字段映射与主键列
     *
     * @param model  数据模型
     * @param fields 模型字段行
     * @return 取数上下文
     */
    private ExtContext context(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields) {
        BizExtSourceDTO source = bizExtSourceService.getByModelId(model.getId());
        AssertUtils.notNull(source, "外部只读模型[" + model.getName() + "]未配置外部数据源");
        SysDynamicDataSourceEntity dataSourceEntity = dynamicDataSourceService.getEnabledById(source.getDatasourceId());
        DataSource dataSource = dynamicDataSourceService.getDataSource(source.getDatasourceId());
        var dialect = DynamicDatabase.from(dataSourceEntity.getDbType());
        var objectSql = dialect.quote(requireIdentifier(source.getObjectName(), "外部表/视图名"));
        var columns = new LinkedHashMap<String, FieldColumn>();
        if (fields != null) {
            for (var field : fields) {
                //C3 读时计算字段无物理列，不参与外部 SELECT；其余字段 extColumn 为空时按 fieldKey 同名列回落
                if (isReadTimeCalc(field)) {
                    continue;
                }
                var key = field.getFieldKey();
                var extColumn = StringUtils.isNotEmpty(field.getExtColumn()) ? field.getExtColumn().trim() : key;
                requireIdentifier(extColumn, "字段[" + key + "]的外部列名");
                var label = StringUtils.isNotEmpty(field.getName()) ? field.getName() : key;
                columns.putIfAbsent(key, new FieldColumn(key, extColumn, label, field.getType(),
                        BizFieldValueConverter.bindingOf(field.getType(), dialect)));
            }
        }
        //主键恒可读：模型未单独配置 id 字段时按同名列 "id" 映射，保证结果行恒含 id
        columns.putIfAbsent(ID_KEY, new FieldColumn(ID_KEY, ID_KEY, "主键", "ID", BizFieldValueConverter.BindingKind.ID));
        return new ExtContext(model, source, dialect, dataSource, objectSql, columns);
    }

    /**
     * 构建 where：租户隔离（若配置）+ 业务筛选；关键字条件以 AND(字段1 LIKE ? OR 字段2 LIKE ?) 追加
     *
     * @param context         取数上下文
     * @param filters         业务筛选
     * @param keywordOrGroups 关键字条件（列名, pattern）
     * @return where 构建器
     */
    private WhereBuilder where(ExtContext context, @Nullable List<BizDataFilter> filters,
                               List<String[]> keywordOrGroups) {
        var where = new WhereBuilder();
        var tenantColumn = context.source().getTenantColumn();
        if (StringUtils.isNotEmpty(tenantColumn)) {
            //租户隔离恒定生效：即使业务本身未声明跨公司，外部表配置了租户列就不允许跨租户读
            where.and(context.dialect().quote(requireIdentifier(tenantColumn, "租户隔离列")) + " = ?",
                    AuthSupport.getCompIdNotNull());
        }
        if (filters != null) {
            for (var filter : filters) {
                appendFilter(context, where, filter);
            }
        }
        if (!keywordOrGroups.isEmpty()) {
            var clauses = new ArrayList<String>(keywordOrGroups.size());
            for (var condition : keywordOrGroups) {
                //关键字只对文本列生效；统一 lower(列) 消除各库默认大小写敏感度差异（PG/Oracle/H2 敏感，MySQL 不敏感）
                clauses.add("lower(" + context.dialect().quote(condition[0]) + ") like ?");
                where.getParams().add(condition[1]);
            }
            where.getClauses().add("(" + String.join(" or ", clauses) + ")");
        }
        return where;
    }

    /**
     * 追加单个筛选条件（字段白名单 + 值类型转换 + 参数绑定）
     *
     * @param context 取数上下文
     * @param where   where 构建器
     * @param filter  筛选条件
     */
    private void appendFilter(ExtContext context, WhereBuilder where, BizDataFilter filter) {
        var mapped = context.columns().get(filter.getField());
        AssertUtils.notNull(mapped, unsupportedField(context, filter.getField(), "筛选"));
        var column = context.dialect().quote(mapped.column());
        var op = filter.getOp() == null ? BizDataFilterOp.eq : filter.getOp();
        switch (op) {
            case eq -> {
                if (filter.getValue() == null) {
                    where.getClauses().add(column + " is null");
                } else {
                    where.and(column + " = ?", convert(mapped, filter.getValue()));
                }
            }
            case ne -> {
                if (filter.getValue() == null) {
                    where.getClauses().add(column + " is not null");
                } else {
                    where.and(column + " <> ?", convert(mapped, filter.getValue()));
                }
            }
            case like -> {
                var text = filter.getValue() == null ? null : String.valueOf(filter.getValue());
                if (StringUtils.isNotEmpty(text)) {
                    //文本列大小写不敏感：SQL 侧 lower(列)、参数侧转小写；非文本列不能套 lower（PG 会报函数不存在）
                    where.and(isTextColumn(mapped) ? "lower(" + column + ") like ?" : column + " like ?",
                            isTextColumn(mapped) ? "%" + text.toLowerCase(Locale.ROOT) + "%" : "%" + text + "%");
                }
            }
            case gt -> where.and(column + " > ?", convert(mapped, filter.getValue()));
            case ge -> where.and(column + " >= ?", convert(mapped, filter.getValue()));
            case lt -> where.and(column + " < ?", convert(mapped, filter.getValue()));
            case le -> where.and(column + " <= ?", convert(mapped, filter.getValue()));
            case in -> appendIn(where, column, collectionOf(filter), mapped, false);
            case notIn -> appendIn(where, column, collectionOf(filter), mapped, true);
            case between -> {
                AssertUtils.notNull(filter.getValue2(), "between算子的第二个值不能为空");
                where.and(column + " between ? and ?", convert(mapped, filter.getValue()), convert(mapped, filter.getValue2()));
            }
            case isNull -> where.getClauses().add(column + " is null");
            case isNotNull -> where.getClauses().add(column + " is not null");
            case fset, jset -> throw new ArgumentException("外部只读模型不支持筛选算子[" + op
                    + "]：仅支持 等于/不等于/包含/范围/集合/为空/不为空");
        }
    }

    /**
     * 追加 in/notIn 条件：空集合按恒假/恒真处理，避免生成非法 SQL
     *
     * @param where     where 构建器
     * @param column    已引用的列名
     * @param values    集合值
     * @param mapped    字段映射
     * @param negate    true=notIn
     */
    private void appendIn(WhereBuilder where, String column, Collection<?> values, FieldColumn mapped, boolean negate) {
        if (values.isEmpty()) {
            where.getClauses().add(negate ? "1 = 1" : "1 = 0");
            return;
        }
        var placeholders = new ArrayList<String>(values.size());
        for (var value : values) {
            placeholders.add("?");
            where.getParams().add(convert(mapped, value));
        }
        where.getClauses().add(column + (negate ? " not in (" : " in (") + String.join(", ", placeholders) + ")");
    }

    /**
     * 构建排序：仅允许已映射字段；未指定时按主键升序保证分页稳定
     *
     * @param context 取数上下文
     * @param orders  排序条件
     * @return order by 子句（恒非空，SQL Server/Oracle 的 offset fetch 依赖它）
     */
    static String orderBy(ExtContext context, @Nullable List<BizDataOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return " order by " + context.dialect().quote(context.columns().get(ID_KEY).column()) + " asc";
        }
        var parts = new ArrayList<String>(orders.size());
        for (var order : orders) {
            var mapped = context.columns().get(order.getField());
            AssertUtils.notNull(mapped, unsupportedField(context, order.getField(), "排序"));
            parts.add(context.dialect().quote(mapped.column())
                    + ("desc".equalsIgnoreCase(order.getDir()) ? " desc" : " asc"));
        }
        return " order by " + String.join(", ", parts);
    }

    /**
     * 关键字条件：仅映射到 TEXT/LONG_TEXT 的字段参与 OR-LIKE
     *
     * @param context       取数上下文
     * @param keywordFields 关键字字段
     * @param keyword       关键字
     * @return 条件列表（列名, pattern）；无文本字段时为空
     */
    private List<String[]> keywordConditions(ExtContext context, @Nullable List<String> keywordFields, String keyword) {
        if (keywordFields == null || keywordFields.isEmpty()) {
            return List.of();
        }
        var conditions = new ArrayList<String[]>(keywordFields.size());
        for (var field : keywordFields) {
            var mapped = context.columns().get(field);
            AssertUtils.notNull(mapped, unsupportedField(context, field, "关键字搜索"));
            if (isTextColumn(mapped)) {
                //pattern 与 SQL 侧的 lower(列) 配对，统一大小写不敏感
                conditions.add(new String[]{mapped.column(), "%" + keyword.toLowerCase(Locale.ROOT) + "%"});
            }
        }
        return conditions;
    }

    /**
     * 判定字段是否文本类（模型声明为 TEXT/LONG_TEXT）
     *
     * @param mapped 字段映射
     * @return true=可参与 LIKE
     */
    private static boolean isTextColumn(FieldColumn mapped) {
        return "TEXT".equals(mapped.type()) || LONG_TEXT_TYPE.equals(mapped.type());
    }

    /**
     * 执行计数 SQL
     *
     * @param context 取数上下文
     * @param where   where 构建器
     * @return 行数
     */
    private long count(ExtContext context, WhereBuilder where) {
        var sql = "select count(1) from " + context.objectSql() + where.sql();
        return execute(context, sql, where.getParams(), rs -> rs.next() ? rs.getLong(1) : 0L);
    }

    /**
     * 执行分页取数 SQL
     *
     * @param context 取数上下文
     * @param where   where 构建器
     * @param orderBy order by 子句
     * @param offset  偏移量
     * @param limit   行数
     * @return 数据行
     */
    private List<Map<String, Object>> rows(ExtContext context, WhereBuilder where, String orderBy, long offset, int limit) {
        var core = "select " + selectList(context) + " from " + context.objectSql() + where.sql() + orderBy;
        var sql = pagedSql(context.dialect(), core, keyProjection(context));
        var params = new ArrayList<>(where.getParams());
        appendPagingParams(context.dialect(), params, offset, limit);
        return execute(context, sql, params, BizExternalQueryHelper::readRows);
    }

    /**
     * 按字段键取投影列（rownum 分页的外层需按内层输出列名取，内层已把物理列 as 成字段键）
     *
     * @param context 取数上下文
     * @return 已引用的字段键清单
     */
    static String keyProjection(ExtContext context) {
        var parts = new ArrayList<String>(context.columns().size());
        for (var column : context.columns().values()) {
            parts.add(context.dialect().quote(column.key()));
        }
        return String.join(", ", parts);
    }

    /**
     * 投影列清单：物理列 AS 字段键；行恒含 id
     *
     * @param context 取数上下文
     * @return select 列表
     */
    static String selectList(ExtContext context) {
        var parts = new ArrayList<String>(context.columns().size());
        for (var column : context.columns().values()) {
            parts.add(context.dialect().quote(column.column()) + " as " + context.dialect().quote(column.key()));
        }
        return String.join(", ", parts);
    }

    /**
     * 组装分页 SQL：分页语法由方言决定（Oracle/达梦走 rownum 双层包装，SQL Server/DB2/SQL92 走
     * {@code offset ? rows fetch next ? rows only}，其余 {@code limit ? offset ?}）；
     * 占位符由 {@link #appendPagingParams} 按同顺序绑定
     *
     * @param dialect    方言
     * @param coreSql    不含分页子句的完整查询（含 where 与 order by）
     * @param projection Oracle/达梦外层投影（按内层输出列名取），其余方言不使用
     * @return 分页 SQL
     */
    static String pagedSql(DynamicDatabase dialect, String coreSql, String projection) {
        return dialect.pagedSql(coreSql, projection);
    }

    /**
     * 按分页方言绑定参数
     *
     * @param dialect 方言
     * @param params  参数列表（原地追加）
     * @param offset  偏移量
     * @param limit   行数
     */
    static void appendPagingParams(DynamicDatabase dialect, List<Object> params, long offset, int limit) {
        dialect.appendPagingParams(params, offset, limit);
    }

    /**
     * 执行查询并读取结果（连接/语句/结果集全部自动关闭；SQL 异常转业务异常）
     *
     * @param context 取数上下文
     * @param sql     SQL（值均为 ? 占位）
     * @param params  参数
     * @param reader  结果读取器
     * @param <T>     返回类型
     * @return 读取结果
     */
    private static <T> T execute(ExtContext context, String sql, List<Object> params, ResultReader<T> reader) {
        try (var connection = context.dataSource().getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            bind(statement, params);
            try (var resultSet = statement.executeQuery()) {
                return reader.read(resultSet);
            }
        } catch (SQLException e) {
            throw new BusinessException(500, "外部只读模型[" + context.model().getName() + "]取数失败：" + e.getMessage());
        }
    }

    /**
     * 参数绑定（null 用 setNull，其余 setObject）
     *
     * @param statement 预编译语句
     * @param params    参数
     * @throws SQLException 绑定失败
     */
    private static void bind(PreparedStatement statement, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            var value = params.get(i);
            if (value == null) {
                statement.setNull(i + 1, Types.NULL);
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }

    /**
     * 读取结果行：列标签即字段键；Clob 归一化为字符串；主键归一为 Long（非数值保留原文）
     *
     * @param resultSet 结果集
     * @return 数据行
     * @throws SQLException 读取失败
     */
    private static List<Map<String, Object>> readRows(ResultSet resultSet) throws SQLException {
        var meta = resultSet.getMetaData();
        var columnCount = meta.getColumnCount();
        var rows = new ArrayList<Map<String, Object>>();
        while (resultSet.next()) {
            rows.add(readRow(resultSet, meta, columnCount));
        }
        return rows;
    }

    /**
     * 读取当前行：列标签即字段键；Clob 归一化为字符串；主键归一为 Long（非数值保留原文）
     *
     * @param resultSet   结果集（游标停在当前行）
     * @param meta        列元数据
     * @param columnCount 列数
     * @return 数据行
     * @throws SQLException 读取失败
     */
    private static Map<String, Object> readRow(ResultSet resultSet, ResultSetMetaData meta, int columnCount)
            throws SQLException {
        var row = new LinkedHashMap<String, Object>(columnCount);
        for (int i = 1; i <= columnCount; i++) {
            var value = resultSet.getObject(i);
            if (value instanceof Clob clob) {
                value = DbUtils.clobToString(clob);
            }
            row.put(meta.getColumnLabel(i), value);
        }
        normalizeId(row);
        return row;
    }

    /**
     * 主键归一：Number 转 Long；纯数字文本转 Long；其余保留原文（外部主键非数值时按字符串展示，详情定位受限）
     *
     * @param row 数据行（原地处理）
     */
    private static void normalizeId(Map<String, Object> row) {
        var value = row.get(ID_KEY);
        if (value instanceof Number number) {
            row.put(ID_KEY, number.longValue());
        } else if (value instanceof CharSequence text) {
            try {
                row.put(ID_KEY, Long.valueOf(text.toString().trim()));
            } catch (NumberFormatException ignored) {
                //非数值主键：保留原文，不做有损转换
            }
        }
    }

    /**
     * 筛选值转换（字段类型 + 方言绑定）
     *
     * @param mapped 字段映射
     * @param value  原始值
     * @return 与列类型匹配的 Java 值
     */
    private static Object convert(FieldColumn mapped, @Nullable Object value) {
        return BizFieldValueConverter.toColumnValue(mapped.binding(), value, mapped.label());
    }

    /**
     * 取筛选值集合（支持 Collection/数组/逗号串/单值）
     *
     * @param filter 筛选条件
     * @return 值集合
     */
    private static Collection<?> collectionOf(BizDataFilter filter) {
        var value = filter.getValue();
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection<?> collection) {
            return collection;
        }
        if (value instanceof Object[] array) {
            return List.of(array);
        }
        if (value instanceof CharSequence text) {
            return StringUtils.isEmpty(text.toString()) ? List.of()
                    : List.of(text.toString().split(","));
        }
        return List.of(value);
    }

    /**
     * 判定读时计算字段（C3 无物理列）
     *
     * @param field 字段行
     * @return true=C3
     */
    private static boolean isReadTimeCalc(SysBizDataModelFieldEntity field) {
        return Boolean.TRUE.equals(field.getCalcEnabled())
                && BizQueryConstants.CALC_STORAGE_READ_TIME.equals(field.getCalcStorage());
    }

    /**
     * 标识符白名单校验
     *
     * @param name  标识符
     * @param label 报错用名称
     * @return 去空白后的标识符
     * @throws ArgumentException 不合法时抛出
     */
    private static String requireIdentifier(String name, String label) {
        AssertUtils.notEmpty(name, label + "不能为空");
        var trimmed = name.trim();
        AssertUtils.isTrue(IDENTIFIER_PATTERN.matcher(trimmed).matches(),
                label + "[" + trimmed + "]不合法：需字母开头，仅含字母/数字/下划线/$，最长64");
        return trimmed;
    }

    /**
     * 未映射字段的统一报错文案（列出可用字段，避免配置者逐个试探）
     *
     * @param context 取数上下文
     * @param field   请求字段
     * @param action  动作名
     * @return 业务异常
     */
    private static ArgumentException unsupportedField(ExtContext context, String field, String action) {
        return new ArgumentException("外部只读模型不支持按字段[" + field + "]" + action
                + "（未映射外部列），可用字段：" + String.join("、", context.columns().keySet()));
    }

    /**
     * 结果读取器（允许抛 SQLException）
     *
     * @param <T> 返回类型
     */
    @FunctionalInterface
    private interface ResultReader<T> {
        /**
         * 读取结果集
         *
         * @param resultSet 结果集
         * @return 读取结果
         * @throws SQLException 读取失败
         */
        T read(ResultSet resultSet) throws SQLException;
    }

    /**
     * 字段映射：逻辑键 → 外部物理列
     *
     * @param key     字段 fieldKey（结果行键）
     * @param column  外部物理列名
     * @param label   字段显示名（错误文案）
     * @param type    模型声明的字段类型
     * @param binding 列值绑定类型
     */
    record FieldColumn(String key, String column, String label, String type,
                               BizFieldValueConverter.BindingKind binding) {
    }

    /**
     * 取数上下文
     *
     * @param model      数据模型
     * @param source     外部源配置
     * @param dialect    方言
     * @param dataSource 连接池
     * @param objectSql  已引用外部对象名
     * @param columns    字段映射（恒含 id）
     */
    record ExtContext(SysBizDataModelEntity model, BizExtSourceDTO source, DynamicDatabase dialect,
                              DataSource dataSource, String objectSql, LinkedHashMap<String, FieldColumn> columns) {
    }

    /**
     * where 构建器：子句与参数按追加顺序一一对应
     */
    private static final class WhereBuilder {
        /**
         * 条件子句
         */
        private final List<String> clauses = new ArrayList<>();
        /**
         * 绑定参数
         */
        private final List<Object> params = new ArrayList<>();

        /**
         * 追加一个条件及参数
         *
         * @param clause 条件子句
         * @param values 参数
         */
        void and(String clause, Object... values) {
            clauses.add(clause);
            Collections.addAll(params, values);
        }

        /**
         * 获取子句列表
         *
         * @return 子句列表
         */
        List<String> getClauses() {
            return clauses;
        }

        /**
         * 获取参数列表
         *
         * @return 参数列表
         */
        List<Object> getParams() {
            return params;
        }

        /**
         * 生成 where 子句
         *
         * @return 空串或 " where ..."
         */
        String sql() {
            return clauses.isEmpty() ? "" : " where " + String.join(" and ", clauses);
        }
    }
}
