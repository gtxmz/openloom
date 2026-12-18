package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.query.BizPageResult;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizData.BizDataSchemaSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：Query 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataQueryService {
    /**
     * 分页总数短缓存时长（秒）：翻页窗口内复用 count，控制总数短暂滞后
     */
    private static final int COUNT_CACHE_SECONDS = 30;
    /**
     * 页码上限：页深超过该值时 OFFSET 已达数百万行，任何数据库都要扫过并丢弃前 N 行，
     * 平台直接拒绝并提示改用筛选条件或导出/流式接口
     */
    static final int MAX_PAGE_NUM = 1000;
    /**
     * 语句超时查询的读取批次行数（仅影响驱动侧批量取数，不影响返回结果集）
     */
    private static final int TIMEOUT_CHUNK_SIZE = 500;
    /**
     * 分页总数短缓存的条件指纹长度上限（字符）：超过该长度说明筛选条件极复杂（超长in集合/大对象），
     * 序列化与摘要成本可能高于一次 count 的收益，此类请求直接执行 count，不读也不写短缓存
     */
    private static final int COUNT_CACHE_FINGERPRINT_MAX = 8192;

    @Inject
    private BizDataFilterSupport filterSupport;
    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizDataSubTableService subTableService;
    @Inject
    private IBizCalcService bizCalcService;
    @Inject
    private BizExternalQueryHelper externalQueryHelper;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private IUserService userService;
    @Inject
    private EasyEntityQuery db;
    @Inject
    private ICacheService cacheService;
    /**
     * 平台默认数据源的语句超时（秒）：easy-query 没有全局超时配置，统一在执行包装层
     * {@code Statement#setQueryTimeout}；小于等于0表示不设置（沿用驱动/数据库默认值）
     */
    @Inject("${open-loom.db.statement-timeout-seconds:30}")
    protected Integer statementTimeoutSeconds;

    EasyPageResult<Map<String, Object>> page(BizDataPageQuery query) {

        var meta = modelMetaService.getMeta(query.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + query.getModelId() + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        //分页硬上限：service 层再裁剪一次（前端可绕过注解校验直接传大 pageSize），
        //超限请求按上限处理而不是抛异常，避免列表页因历史页码参数直接不可用；
        //需要整表数据的场景走导出任务（BizExportTaskService），不受本上限影响
        var pageNum = PageInfo.clampPageNum(query.getPageNum());
        var pageSize = PageInfo.clampPageSize(query.getPageSize());
        //深页上限：pageNum 此前只限下界（math.max(1,...)），请求第 10 万页会生成千万级 OFFSET，
        //数据库必须扫过并丢弃前 N 行；超过上限直接拒绝并提示走筛选条件或导出，避免单请求打满连接
        AssertUtils.isTrue(pageNum <= MAX_PAGE_NUM,
                "页码[" + pageNum + "]超过上限[" + MAX_PAGE_NUM + "]，请补充筛选条件缩小范围，大批量数据请使用导出");
        //外部只读模型：不走动态表查询，直接读外部连接池（列映射/租户隔离/方言分页由取数器统一处理）
        if (BizDataSchemaSupport.isExternal(model)) {
            var externalResult = externalQueryHelper.page(model, fields, BizDataFilterSupport.externalFilters(query), query.getOrders(),
                    pageNum, pageSize);
            applyRowPipeline(model.getId(), externalResult.getData());
            return externalResult;
        }
        var queryable = filterSupport.buildQueryable(model, fields, query);
        //深分页优化：同条件总数 30 秒内复用，翻页时避免每页重复 count(*)；当页数据仍实时查询
        var total = countWithShortCache(model.getId(), query, queryable);
        var offset = (long) (pageNum - 1) * pageSize;
        var rows = queryListWithTimeout(queryable.limit(offset, pageSize));
        applyRowPipeline(model.getId(), rows);
        return new BizPageResult(total, rows, BizQueryConstants.TOTAL_EXACT, List.of(), List.of());
    
    }

    /**
     * 带语句超时执行列表查询：平台业务查询此前没有任何语句级超时，慢查询（缺索引、深 offset、
     * 模糊全扫）会长期占用连接池连接直至线程排队；这里统一在执行包装层 {@code setQueryTimeout}，
     * 超时由驱动中断并抛出数据库异常，连接随流关闭归还
     *
     * @param queryable 待执行查询（已带 limit/order）
     * @return 结果行
     */
    List<Map<String, Object>> queryListWithTimeout(MapQueryable queryable) {

        int timeout = statementTimeoutSeconds == null ? 0 : statementTimeoutSeconds;
        if (timeout <= 0) {
            return queryable.toList();
        }
        JdbcStreamResult<Map<String, Object>> stream = null;
        try {
            stream = queryable.toStreamResult(statement -> statement.setQueryTimeout(timeout));
            var rows = new ArrayList<Map<String, Object>>();
            stream.toChunkIf(TIMEOUT_CHUNK_SIZE, chunk -> {
                rows.addAll(chunk);
                return true;
            });
            return rows;
        } catch (SQLException e) {
            throw new BusinessException(500, "数据查询失败（可能已超时）：" + e.getMessage());
        } finally {
            closeStream(stream);
        }
    }

    /**
     * 同条件分页总数短缓存：键由模型、租户与完整过滤条件指纹组成，翻页窗口内复用 count，
     * 避免深分页每页重复 count(*)；总数最多滞后 {@value #COUNT_CACHE_SECONDS} 秒，当页数据不受影响
     * <p>键仍由完整 JSON 序列化（params/filters/injectedFilters）派生，不做结构化裁剪，
     * 保证等价条件必然同键、不同条件不会误命中；摘要改用 MD5（同为定长十六进制），
     * 相比 SHA256 摘要开销更低；条件指纹超过 {@value #COUNT_CACHE_FINGERPRINT_MAX} 字符时
     * 直接执行 count 并跳过短缓存读写（极复杂筛选占比极低，不值得为其付建键成本）。</p>
     *
     * @param modelId   模型ID
     * @param query     分页查询条件
     * @param queryable 已构建的查询（未命中缓存时执行 count）
     * @return 总行数
     */
    private long countWithShortCache(Long modelId, BizDataPageQuery query, MapQueryable queryable) {
        var fingerprint = modelId + "|" + AuthSupport.getCompId() + "|" + query.getPlanId() + "|"
                + JsonUtils.serialize(query.getParams()) + "|" + JsonUtils.serialize(query.getFilters()) + "|"
                + JsonUtils.serialize(query.getInjectedFilters());
        //超长参数跳过短缓存：不查也不写，直接执行同一条 count（与缓存未命中的执行路径完全一致）
        if (fingerprint.length() > COUNT_CACHE_FINGERPRINT_MAX) {
            return queryable.count();
        }
        var key = CacheKey.BIZ_PAGE_COUNT + HashUtils.md5(fingerprint);
        var total = cacheService.getOrStore(key, Long.class, COUNT_CACHE_SECONDS, queryable::count);
        return total == null ? 0L : total;
    }

    void streamRows(BizDataPageQuery query, int fetchSize, int chunkSize,
                           Consumer<List<Map<String, Object>>> sink) {

        AssertUtils.isTrue(fetchSize > 0, "流式取数的fetchSize必须为正数");
        AssertUtils.isTrue(chunkSize > 0, "流式取数的批次行数必须为正数");
        var meta = modelMetaService.getMeta(query.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + query.getModelId() + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            externalQueryHelper.streamRows(model, fields, BizDataFilterSupport.externalFilters(query), query.getOrders(),
                    fetchSize, chunkSize, sink);
            return;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        streamQueryable(filterSupport.buildQueryable(model, fields, query), database, fetchSize, chunkSize, sink);
    
    }

    /**
         * 以游标方式执行查询并逐批回调：单条 SELECT 边读边消费，不持有结果集副本。
         *
         * @param queryable 待执行查询
         * @param database  方言（决定连接的事务与隔离级别策略）
         * @param fetchSize 游标每次获取的行数
         * @param chunkSize 每批回调的行数
         * @param sink      批次消费者（抛异常即中断游标）
         */
    void streamQueryable(MapQueryable queryable, DynamicDatabase database, int fetchSize, int chunkSize,
                                 Consumer<List<Map<String, Object>>> sink) {

        var holder = new AtomicReference<Connection>();
        int statementTimeout = statementTimeoutSeconds == null ? 0 : statementTimeoutSeconds;
        JdbcStreamResult<Map<String, Object>> stream = null;
        try {
            stream = queryable.toStreamResult(statement -> BizDataQueryService.applyFetchStrategy(holder, statement, database, fetchSize, statementTimeout));
            stream.toChunkIf(chunkSize, chunk -> {
                sink.accept(chunk);
                return true;
            });
        } catch (SQLException e) {
            throw new BusinessException(500, "数据流式读取失败：" + e.getMessage());
        } finally {
            //先复位连接（此时连接仍专属本次查询）再关闭游标释放连接
            BizDataQueryService.resetSnapshotConnection(holder.get());
            BizDataQueryService.closeStream(stream);
        }
    
    }

    /**
         * 配置游标读取的 JDBC 参数，并按方言决定是否提升快照隔离。
         * <p>PG 族/DB2 在 READ COMMITTED 下游标每次 FETCH 取新快照，读取期间别人提交的增删改会混进结果，
         * 必须显式开启事务并提到可重复读；MySQL/Oracle/SQL Server 的游标本身是语句级一致读，不额外处理。</p>
         *
         * @param holder    连接持有者（需提升隔离时回填，供读取结束后复位）
         * @param statement 已创建的语句（执行前配置）
         * @param database  方言
         * @param fetchSize 游标每次获取的行数
         * @param queryTimeoutSeconds 语句超时秒数（小于等于0表示不设置）
         * @throws SQLException 设置失败
         */
    static void applyFetchStrategy(AtomicReference<Connection> holder, Statement statement,
                                           DynamicDatabase database, int fetchSize, int queryTimeoutSeconds) throws SQLException {

        //游标查询同样施加语句超时：单条大查询（导出/流式遍历）挂住会持续占用连接
        if (queryTimeoutSeconds > 0) {
            statement.setQueryTimeout(queryTimeoutSeconds);
        }
        statement.setFetchSize(fetchSize);
        if (database.cursorSnapshotStable()) {
            return;
        }
        var connection = statement.getConnection();
        connection.setAutoCommit(false);
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        holder.set(connection);
    
    }

    /**
         * 复位流式读取临时开启的事务：回滚只读快照并恢复自动提交，避免连接带着事务状态回池
         *
         * @param connection 需要复位的连接（未提升隔离时为 null）
         */
    static void resetSnapshotConnection(@Nullable Connection connection) {

        if (connection == null) {
            return;
        }
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            log.warn("流式读取结束后复位数据库连接失败：{}", e.getMessage());
        }
    
    }

    /**
         * 静默关闭流式结果集（资源释放失败不覆盖业务异常）
         *
         * @param stream 流式结果集，可为 null
         */
    static void closeStream(@Nullable JdbcStreamResult<?> stream) {

        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (SQLException e) {
            log.warn("流式读取结果集关闭失败：{}", e.getMessage());
        }
    
    }

    /**
         * 结果行后处理管线：Clob 归一化 → 加密列解密 → 数组列反序列化 → 人名回填 → 流程列回填 → 对象引用回填。
         * <p>模型直查与查询脚本结果共用同一条管线，保证脚本取数与模型直查的输出逐字段同口径；
         * 顺序不可调换（人名/流程列依赖解密后的值，引用回填在原行上追加合成键）。</p>
         *
         * @param modelId 数据模型ID
         * @param rows    数据行列表（原地处理，可为空集合）
         */
    void applyRowPipeline(Long modelId, List<Map<String, Object>> rows) {

        if (ListUtils.isEmpty(rows)) {
            return;
        }
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var fields = meta.getFields();
        rows.forEach(BizDataRowSupport::normalizeRow);
        FieldEncryptor.decryptRows(fields, rows);
        BizDataRowSupport.deserializeArrayRows(fields, rows);
        fillUserNames(rows);
        fillFlowColumns(rows, meta.getModel().getId());
        subTableService.fillObjectRefs(fields, rows);
        //读时计算（C3）：展示型计算字段在全部读后处理之后求值，不落库；失败按行追加 __calcWarnings
        bizCalcService.applyReadTime(modelId, rows);
    
    }

    List<Map<String, Object>> readRows(Long modelId, List<BizDataFilter> filters, List<BizDataOrder> orders,
                                              Integer offset, Integer limit) {

        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            return externalQueryHelper.rows(model, fields, filters, orders, offset, limit);
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var allowColumns = schemaSupport.allowColumns(model, fields);
        var encryptTypes = FieldEncryptor.encryptTypes(fields);
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var bindings = BizDataFilterSupport.filterBindings(fields, database);
        var queryable = client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            filterSupport.appendCompFilter(p, model, schemaSupport.isCrossCompany(model), builtins);
            filterSupport.applyFilters(p, filters, allowColumns, encryptTypes, bindings);
        });
        if (ListUtils.isNotEmpty(orders)) {
            for (var order : orders) {
                var col = schemaSupport.checkColumn(order.getField(), allowColumns);
                BizDataFilterSupport.assertSortAllowed(encryptTypes, col);
                queryable = queryable.orderBy(o -> o.getOrderBy(0).column(col), !"desc".equalsIgnoreCase(order.getDir()));
            }
        } else {
            queryable = queryable.orderBy(o -> o.getOrderBy(0).column(Entity.Fields.id), false);
        }
        int start = offset == null || offset < 0 ? 0 : offset;
        int maxRows = hardLimitedRows(limit);
        var rows = queryListWithTimeout(queryable.limit(start, maxRows));
        assertWithinHardLimit(rows.size(), limit);
        if (ListUtils.isNotEmpty(rows)) {
            rows.forEach(BizDataRowSupport::normalizeRow);
            FieldEncryptor.decryptRows(fields, rows);
            BizDataRowSupport.deserializeArrayRows(fields, rows);
        }
        return rows;
    
    }

    /**
     * 计算单次查询行数：显式上限超过硬上限直接报错；全量模式多取一行用于判定是否超限
     *
     * @param limit 调用方上限（null/非正数表示全量）
     * @return 实际 limit
     */
    static int hardLimitedRows(Integer limit) {
        if (limit != null && limit > BizQueryConstants.HARD_MAX_ROWS) {
            throw new BusinessException("单次查询行数上限为 " + BizQueryConstants.HARD_MAX_ROWS + " 条，请分页获取");
        }
        return limit == null || limit <= 0 ? BizQueryConstants.HARD_MAX_ROWS + 1 : limit;
    }

    /**
     * 全量模式结果超过硬上限时显式报错（避免静默截断造成数据不完整）
     *
     * @param size  实际行数
     * @param limit 调用方上限（null/非正数表示全量）
     */
    static void assertWithinHardLimit(int size, Integer limit) {
        if ((limit == null || limit <= 0) && size > BizQueryConstants.HARD_MAX_ROWS) {
            throw new BusinessException("查询结果超过单次上限 " + BizQueryConstants.HARD_MAX_ROWS
                    + " 条，请分页或缩小筛选范围");
        }
    }

    void updateCalcValues(Long modelId, Long recordId, Map<String, Object> values) {

        if (recordId == null || values == null || values.isEmpty()) {
            return;
        }
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "更新计算值");
        var fieldByColumn = meta.getFields().stream()
                .filter(f -> !BizDataSchemaSupport.builtinColumnKeys(model.getModelType()).contains(f.getFieldKey()))
                .collect(Collectors.toMap(SysBizDataModelFieldEntity::getFieldKey, f -> f, (a, _) -> a));
        var updateData = new LinkedHashMap<String, Object>();
        for (var entry : values.entrySet()) {
            if (fieldByColumn.containsKey(entry.getKey())) {
                updateData.put(entry.getKey(), entry.getValue());
            }
        }
        if (updateData.isEmpty()) {
            return;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        //值与提交写入同口径归一：驱动拿到的不是「数字串/日期串」，而是列类型匹配的 Java 值
        BizDataSubTableService.normalizeMainData(updateData, fieldByColumn, DynamicDatabase.from(DbUtils.getDbType(client)));
        //只带目标列 + 主键：审计列与版本列不参与，系统重算不表现为人工修改
        updateData.put(Entity.Fields.id, recordId);
        var whereColumns = new ArrayList<String>();
        whereColumns.add(Entity.Fields.id);
        //补公司隔离定位条件：模型为隔离业务且表有 comp_id 列时，计算值只能改当前租户的可见行（防按主键跨租户改写）
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), meta.getFields());
        if (schemaSupport.isCrossCompany(model) && builtins.contains(COMPANY_COLUMN)) {
            updateData.put(COMPANY_COLUMN, AuthSupport.getCompIdNotNull());
            whereColumns.add(COMPANY_COLUMN);
        }
        if (client.mapUpdatable(updateData).whereColumns(whereColumns.toArray(String[]::new))
                .asTable(schemaSupport.getTableName(model)).executeRows() == 0) {
            throw new UpdateException();
        }
    
    }

    /**
         * 关键字模糊取数（选择器 MODEL 方式的读通道）：对指定字段做 OR-LIKE，
         * 自动追加逻辑删除与租户/公司隔离过滤；字段经模型白名单校验，AES 加密列拒绝（密文不可子串匹配），
         * Token 加密列按密文 pattern 匹配（与筛选算子同口径）
         *
         * @param modelId       数据模型ID
         * @param keywordFields 关键字搜索字段（模型字段键，不可为空）
         * @param keyword       关键字（原样参与 LIKE，调用方负责非空判定）
         * @param offset        偏移量（null或负数按0）
         * @param limit         最大行数（null或非正数按全局硬上限）
         * @return 数据行列表（Clob已归一化、加密列已解密、数组列已反序列化；不含人名/流程列/引用回填）
         */
    List<Map<String, Object>> keywordRows(Long modelId, List<String> keywordFields, String keyword,
                                                 Integer offset, Integer limit) {

        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            return externalQueryHelper.keywordRows(model, fields, keywordFields, keyword, offset, limit);
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var conditions = keywordConditions(model, fields, keywordFields, keyword);
        //配置了搜索字段但一个条件也没生成（Token 列空词）时不能当无条件查询处理，否则等于开放全量
        if (ListUtils.isNotEmpty(keywordFields) && conditions.isEmpty()) {
            return List.of();
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        var queryable = client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            filterSupport.appendCompFilter(p, model, schemaSupport.isCrossCompany(model), builtins);
            if (!conditions.isEmpty()) {
                BizDataQueryService.appendKeywordConditions(p, conditions);
            }
        }).orderBy(o -> o.getOrderBy(0).column(Entity.Fields.id), false);
        int start = offset == null || offset < 0 ? 0 : offset;
        int maxRows = hardLimitedRows(limit);
        var rows = queryListWithTimeout(queryable.limit(start, maxRows));
        assertWithinHardLimit(rows.size(), limit);
        if (ListUtils.isNotEmpty(rows)) {
            rows.forEach(BizDataRowSupport::normalizeRow);
            FieldEncryptor.decryptRows(fields, rows);
            BizDataRowSupport.deserializeArrayRows(fields, rows);
        }
        return rows;
    
    }

    /**
         * 关键字模糊计数（与 {@link #keywordRows} 同口径，选择器分页总数用）
         *
         * @param modelId       数据模型ID
         * @param keywordFields 关键字搜索字段（模型字段键，不可为空）
         * @param keyword       关键字
         * @return 命中行数
         */
    long keywordCount(Long modelId, List<String> keywordFields, String keyword) {

        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            return externalQueryHelper.keywordCount(model, fields, keywordFields, keyword);
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var conditions = keywordConditions(model, fields, keywordFields, keyword);
        if (ListUtils.isNotEmpty(keywordFields) && conditions.isEmpty()) {
            return 0L;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        return client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            filterSupport.appendCompFilter(p, model, schemaSupport.isCrossCompany(model), builtins);
            if (!conditions.isEmpty()) {
                BizDataQueryService.appendKeywordConditions(p, conditions);
            }
        }).count();
    
    }

    /**
         * 父级取值存在性批量判定（选择器逐级加载的 hasChildren）：库内一次去重查询
         * <p>取值按列绑定类型转换后等值比对，自动追加逻辑删除与租户/公司隔离过滤；
         * AES 加密列不可比对（密文不支持等值搜索），Token 列按密文匹配、取出后解密。
         * 外部数据源回落通用取数门面扫描。</p>
         *
         * @param modelId     数据模型ID
         * @param parentField 父级字段键
         * @param values      待判定的父级取值集合（内部按 500 分批）
         * @return 已作为父级出现过的取值文本集合
         */
    Set<String> existingParentValues(Long modelId, String parentField, Collection<?> values) {

        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        var allowColumns = schemaSupport.allowColumns(model, fields);
        var col = schemaSupport.checkColumn(parentField, allowColumns);
        var encryptTypes = FieldEncryptor.encryptTypes(fields);
        var encryptType = encryptTypes.get(col);
        BizDataFilterSupport.assertSearchAllowed(encryptType, col);
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var client = DbUtils.getEasyQueryClientNotNull();
        var bindings = BizDataFilterSupport.filterBindings(fields, DynamicDatabase.from(DbUtils.getDbType(client)));
        var result = new HashSet<String>();
        for (var chunk : ListUtils.splitList(new ArrayList<>(values), BizQueryConstants.IDS_CHUNK)) {
            var filter = new BizDataFilter();
            filter.setField(col);
            filter.setOp(BizDataFilterOp.in);
            filter.setValue(chunk);
            List<Map<String, Object>> rows;
            if (BizDataSchemaSupport.isExternal(model)) {
                rows = externalQueryHelper.rows(model, fields, List.of(filter), null, 0,
                        BizQueryConstants.HARD_MAX_ROWS);
            } else {
                rows = client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
                    WherePredicate<?> p = w.getWherePredicate(0);
                    if (builtins.contains(Entity.Fields.deleted)) {
                        p.eq(Entity.Fields.deleted, false);
                    }
                    filterSupport.appendCompFilter(p, model, schemaSupport.isCrossCompany(model), builtins);
                    filterSupport.applyFilters(p, List.of(filter), allowColumns, encryptTypes, bindings);
                }).select(s -> s.getSelector(0).column(col)).distinct()
                        .limit(0, BizQueryConstants.HARD_MAX_ROWS).toList();
            }
            for (var row : rows) {
                var raw = row.get(col);
                var text = raw instanceof Clob clob ? BizDataSchemaSupport.clobToString(clob) : (raw == null ? null : String.valueOf(raw));
                if (StringUtils.isEmpty(text)) {
                    continue;
                }
                result.add(encryptType == EncryptType.TOKEN ? FieldEncryptor.decryptValue(col, text) : text);
            }
        }
        return result;
    
    }

    /**
         * 构建关键字 OR-LIKE 条件（列名, pattern）
         *
         * @param model         数据模型（内置列按模型类型取清单）
         * @param fields        模型字段
         * @param keywordFields 关键字搜索字段
         * @param keyword       关键字
         * @return 条件列表；字段全部为空时返回空列表
         */
    List<String[]> keywordConditions(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                                             List<String> keywordFields, String keyword) {

        if (ListUtils.isEmpty(keywordFields)) {
            return List.of();
        }
        var allowColumns = schemaSupport.allowColumns(model, fields);
        var encryptTypes = FieldEncryptor.encryptTypes(fields);
        var conditions = new ArrayList<String[]>(keywordFields.size());
        for (var field : keywordFields) {
            var col = schemaSupport.checkColumn(field, allowColumns);
            var encryptType = encryptTypes.get(col);
            BizDataFilterSupport.assertSearchAllowed(encryptType, col);
            if (encryptType == EncryptType.TOKEN) {
                var pattern = FieldEncryptor.likePattern(keyword);
                if (StringUtils.isNotEmpty(pattern)) {
                    conditions.add(new String[]{col, pattern});
                }
            } else {
                //关键字按字面量匹配：% 与 _ 转义并限制通配符数量，避免一个 "%" 变成全列模糊扫描
                conditions.add(new String[]{col, "%" + BizDataFilterSupport.escapeLikeValue(keyword, col) + "%"});
            }
        }
        return conditions;
    
    }

    /**
         * 追加关键字 OR-LIKE 条件组（多字段任一命中）
         *
         * @param p          查询谓词
         * @param conditions 条件列表（列名, pattern）
         */
    static void appendKeywordConditions(WherePredicate<?> p, List<String[]> conditions) {

        p.and(() -> p.or(() -> {
            for (var condition : conditions) {
                p.like(condition[0], condition[1]);
            }
        }));
    
    }

    long countRows(Long modelId, List<BizDataFilter> filters) {

        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            return externalQueryHelper.count(model, fields, filters);
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var allowColumns = schemaSupport.allowColumns(model, fields);
        var encryptTypes = FieldEncryptor.encryptTypes(fields);
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var bindings = BizDataFilterSupport.filterBindings(fields, database);
        return client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            filterSupport.appendCompFilter(p, model, schemaSupport.isCrossCompany(model), builtins);
            filterSupport.applyFilters(p, filters, allowColumns, encryptTypes, bindings);
        }).count();
    
    }

    /**
         * 查询指定字段库内去重值（distinct 非空值，供业务列表查询下拉选项）
         * 自动追加逻辑删除与租户/公司隔离过滤；返回值上限 {@link #SEARCH_OPTIONS_MAX} 条
         *
         * @param modelId 数据模型ID
         * @param field   字段列名（经模型字段+内置列白名单校验）
         * @return 去重去空后的字符串值列表
         */
    List<String> searchOptions(Long modelId, String field) {

        var model = schemaSupport.getModel(modelId);
        var fields = schemaSupport.getModelFields(model.getId());
        if (BizDataSchemaSupport.isExternal(model)) {
            return externalQueryHelper.searchOptions(model, fields, field);
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var col = schemaSupport.checkColumn(field, schemaSupport.allowColumns(model, fields));
        //AES 方式不支持任何搜索条件（去重查询本质是搜索场景），Token 走解密展示
        var encryptType = FieldEncryptor.encryptTypes(fields).get(col);
        BizDataFilterSupport.assertSearchAllowed(encryptType, col);
        boolean cross = schemaSupport.isCrossCompany(model);
        var client = DbUtils.getEasyQueryClientNotNull();
        var rows = client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            filterSupport.appendCompFilter(p, model, cross, builtins);
        }).select(s -> s.getSelector(0).column(col)).distinct().limit(0, SEARCH_OPTIONS_MAX).toList();
        return rows.stream().map(row -> row.get(col))
                .filter(Objects::nonNull)
                .map(v -> v instanceof Clob clob ? BizDataSchemaSupport.clobToString(clob) : String.valueOf(v))
                .map(v -> encryptType == EncryptType.TOKEN ? FieldEncryptor.decryptValue(col, v) : v)
                .map(String::trim).filter(StringUtils::isNotEmpty)
                .distinct().toList();
    
    }

    /**
         * 按流程伪字段筛选条件反查业务数据ID集合（流程实例表与业务动态表分步查询，兼容多数据源；
         * 多个流程条件按 AND 组合，仅支持 eq/ne/like 算子）
         *
         * @param modelId     主表模型ID
         * @param flowFilters 流程伪字段筛选条件（field 为 flowState/flowCurrentNodeNames）
         * @return 业务数据ID集合；命中实例数超过 {@link #FLOW_FILTER_MAX_IDS} 时返回 {@link #FLOW_NO_MATCH_IDS}（视为条件过宽无匹配）
         */
    List<Long> queryFlowDataIds(Long modelId, List<BizDataFilter> flowFilters) {

        var queryable = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId));
        for (var filter : flowFilters) {
            var op = filter.getOp() == null ? BizDataFilterOp.eq : filter.getOp();
            //实体代理谓词要求 String，统一在循环头转换（两流程字段均为字符串值）
            var value = String.valueOf(filter.getValue());
            if (FLOW_FIELD_STATE.equals(filter.getField())) {
                if (op == BizDataFilterOp.ne) {
                    queryable = queryable.where(i -> i.state().ne(value));
                } else {
                    queryable = queryable.where(i -> i.state().eq(value));
                }
            } else if (op == BizDataFilterOp.like) {
                queryable = queryable.where(i -> i.currentNodeNames().like(value));
            } else if (op == BizDataFilterOp.ne) {
                queryable = queryable.where(i -> i.currentNodeNames().ne(value));
            } else {
                queryable = queryable.where(i -> i.currentNodeNames().eq(value));
            }
        }
        var instances = queryable.limit(FLOW_FILTER_MAX_IDS + 1).toList();
        if (instances.size() > FLOW_FILTER_MAX_IDS) {
            return FLOW_NO_MATCH_IDS;
        }
        return instances.stream().map(SysFlowInstanceEntity::getDataId).filter(Objects::nonNull).distinct().toList();
    
    }

    /**
         * 分页结果回填流程状态/当前节点/流程标题（每行取该数据最新一条流程实例的值；无实例的行不添加字段）。
         * 当前节点取实例冗余列：在途=存活节点，终态=最后到达节点（由 finishInstance 写入）。
         * 流程标题在编辑在途（最新实例有 PENDING 暂存）时回退为最近一次审批通过实例的标题，
         * 与详情/编辑页的正式数据口径一致；无审批通过历史则不注入。
         * <p>批量拆分生成的行没有自身实例，反查流程关联记录（instanceId 非空的行）回填来源流程状态与标题——
         * 拆分行只可能在来源实例终态后生成，关联快照即为终态；关联表当前节点列被标题复用，当前节点暂为空。</p>
         *
         * @param rows    分页结果行
         * @param modelId 主表模型ID
         */
    void fillFlowColumns(List<Map<String, Object>> rows, Long modelId) {

        var dataIds = rows.stream().map(r -> schemaSupport.toLong(r.get(Entity.Fields.id))).filter(Objects::nonNull).distinct().toList();
        if (dataIds.isEmpty()) {
            return;
        }
        var latestByDataId = new HashMap<Long, SysFlowInstanceEntity>();
        var approvedByDataId = new HashMap<Long, SysFlowInstanceEntity>();
        db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().in(dataIds))
                .orderBy(i -> i.id().desc())
                .toList()
                .forEach(i -> {
                    latestByDataId.putIfAbsent(i.getDataId(), i);
                    if (FlowConst.STATE_APPROVED.equals(i.getState())) {
                        approvedByDataId.putIfAbsent(i.getDataId(), i);
                    }
                });
        var missedIds = dataIds.stream().filter(id -> !latestByDataId.containsKey(id)).toList();
        var relByDataId = new HashMap<Long, SysBizFlowRelEntity>();
        if (!missedIds.isEmpty()) {
            db.queryable(SysBizFlowRelEntity.class)
                    .where(r -> r.modelId().eq(modelId))
                    .where(r -> r.dataId().in(missedIds))
                    .where(r -> r.instanceId().isNotNull())
                    .orderBy(r -> r.id().desc())
                    .toList()
                    .forEach(r -> relByDataId.putIfAbsent(r.getDataId(), r));
        }
        var pendingInstanceIds = new HashSet<Long>();
        var latestInstanceIds = latestByDataId.values().stream().map(SysFlowInstanceEntity::getId).toList();
        if (!latestInstanceIds.isEmpty()) {
            db.queryable(SysBizDataPendingEntity.class)
                    .where(p -> p.instanceId().in(latestInstanceIds))
                    .where(p -> p.status().eq(FlowConst.EDIT_PENDING))
                    .toList()
                    .forEach(p -> pendingInstanceIds.add(p.getInstanceId()));
        }
        rows.forEach(row -> {
            var dataId = schemaSupport.toLong(row.get(Entity.Fields.id));
            var instance = latestByDataId.get(dataId);
            if (instance != null) {
                row.put(FLOW_FIELD_STATE, instance.getState());
                row.put(FLOW_FIELD_CURRENT_NODE, instance.getCurrentNodeNames());
                //编辑在途：标题回退显示最近一次审批通过的正式标题（待生效新标题只在任务办理页可见）；无审批通过历史则不注入
                String title;
                if (pendingInstanceIds.contains(instance.getId())) {
                    var approved = approvedByDataId.get(dataId);
                    title = approved == null ? null : approved.getTitle();
                } else {
                    title = instance.getTitle();
                }
                if (title != null) {
                    row.put(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY, title);
                }
                return;
            }
            var rel = relByDataId.get(dataId);
            if (rel != null) {
                row.put(FLOW_FIELD_STATE, rel.getState());
                row.put(FLOW_FIELD_CURRENT_NODE, "");
                row.put(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY, rel.getCurrentNodeName());
            }
        });
    
    }

    /**
         * 分页结果回填创建人/更新人姓名（createByName/updateByName，支撑列表内置列）
         *
         * @param rows 分页结果行
         */
    void fillUserNames(List<Map<String, Object>> rows) {

        var ids = new HashSet<Long>();
        for (var row : rows) {
            collectUserId(ids, row.get(columnName(Entity.Fields.createBy)));
            collectUserId(ids, row.get(columnName(Entity.Fields.updateBy)));
        }
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(new ArrayList<>(ids), null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        for (var row : rows) {
            row.put("createByName", nameById.get(schemaSupport.toLong(row.get(columnName(Entity.Fields.createBy)))));
            row.put("updateByName", nameById.get(schemaSupport.toLong(row.get(columnName(Entity.Fields.updateBy)))));
        }
    
    }

    /**
         * 收集非空用户ID（map 查询的 ID 型列可能返回 Long/Integer/BigDecimal）
         *
         * @param ids   用户ID集合（原地写入）
         * @param value 创建/更新人列值
         */
    void collectUserId(Set<Long> ids, Object value) {

        var id = schemaSupport.toLong(value);
        if (id != null) {
            ids.add(id);
        }
    
    }

    Map<String, Object> getDetail(Long modelId, Long id) {

        var model = schemaSupport.getModel(modelId);
        var fields = schemaSupport.getModelFields(model.getId());
        if (BizDataSchemaSupport.isExternal(model)) {
            var externalRow = externalQueryHelper.byId(model, fields, id);
            if (externalRow == null) {
                throw new BusinessException(404, "数据不存在");
            }
            applyRowPipeline(model.getId(), List.of(externalRow));
            return externalRow;
        }
        var row = filterSupport.scopedQueryable(model, BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields), DbUtils.getEasyQueryClientNotNull())
                .where(w -> w.getWherePredicate(0).eq(Entity.Fields.id, id))
                .limit(0, 1).firstOrNull();
        if (row == null) {
            throw new BusinessException(404, "数据不存在");
        }
        BizDataRowSupport.normalizeRow(row);
        FieldEncryptor.decryptRows(fields, List.of(row));
        BizDataRowSupport.deserializeArrayRows(fields, List.of(row));
        subTableService.fillSubRows(model, row);
        subTableService.fillObjectRefs(fields, List.of(row));
        //读时计算（C3）：详情同样按展示口径求值，不落库（失败按行追加 __calcWarnings）
        bizCalcService.applyReadTime(modelId, List.of(row));
        return row;
    
    }

    Map<String, Object> readDataRow(Long modelId, Long dataId) {

        AssertUtils.notNull(dataId, "数据ID不能为空");
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var fields = meta.getFields();
        if (BizDataSchemaSupport.isExternal(model)) {
            var externalRow = externalQueryHelper.byId(model, fields, dataId);
            if (externalRow != null) {
                applyRowPipeline(model.getId(), List.of(externalRow));
            }
            return externalRow;
        }
        var row = filterSupport.scopedQueryable(model, BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields), DbUtils.getEasyQueryClientNotNull())
                .where(w -> w.getWherePredicate(0).eq(Entity.Fields.id, dataId))
                .limit(0, 1).firstOrNull();
        if (row == null) {
            return null;
        }
        BizDataRowSupport.normalizeRow(row);
        FieldEncryptor.decryptRows(fields, List.of(row));
        BizDataRowSupport.deserializeArrayRows(fields, List.of(row));
        subTableService.fillSubRows(model, row);
        subTableService.fillObjectRefs(fields, List.of(row));
        return row;
    
    }

    LocalDateTime readDataCreateTime(Long modelId, Long dataId) {

        AssertUtils.notNull(dataId, "数据ID不能为空");
        var model = schemaSupport.getModel(modelId);
        //外部只读模型无平台变更日志年分片概念，返回 null 由调用方按无创建时间处理
        if (BizDataSchemaSupport.isExternal(model)) {
            return null;
        }
        //raw 读取不过滤逻辑删除：已逻辑删除的数据行打开流程表单时仍需解析年份路由年表
        return BizChangeLogStore.shardKeyOf(rowSupport.readRawRow(model, dataId, DbUtils.getEasyQueryClientNotNull()));
    
    }

    Map<Long, String> billNoMap(Long modelId, List<Long> dataIds) {

        if (modelId == null || ListUtils.isEmpty(dataIds)) {
            return Map.of();
        }
        var meta = modelMetaService.getMeta(modelId);
        if (meta == null) {
            //模型已删除：单据号不展示，不阻断待办列表
            return Map.of();
        }
        var model = meta.getModel();
        var distinctIds = dataIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        //外部只读模型无平台单据号列
        if (BizDataSchemaSupport.isExternal(model)) {
            return Map.of();
        }
        var rows = filterSupport.scopedQueryable(model, BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), meta.getFields()), DbUtils.getEasyQueryClientNotNull())
                .where(w -> w.getWherePredicate(0).in(Entity.Fields.id, distinctIds))
                .toList();
        var result = new HashMap<Long, String>(rows.size());
        for (var row : rows) {
            var id = row.get(Entity.Fields.id);
            var billNo = row.get(BILL_NO_COLUMN);
            if (id instanceof Number number && billNo != null) {
                result.put(number.longValue(), String.valueOf(billNo));
            }
        }
        return result;
    
    }
}
