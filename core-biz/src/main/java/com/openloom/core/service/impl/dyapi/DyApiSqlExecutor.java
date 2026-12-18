package com.openloom.core.service.impl.dyapi;

import com.easy.query.core.api.client.EasyQueryClient;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dyapi.DyApiField;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.utils.SqlTemplateRenderer;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手写SQL动态接口执行器：SQL 模板中的 {@code {{ SnEL表达式 }}} 逐个求值为 JDBC 参数绑定执行（值永不拼入 SQL 文本）
 * <p>表达式上下文变量（与脚本类命名对齐）：query（URL/表单参数，键→首值）、body（请求体原文）、
 * jsonBody（请求体 JSON 解析结果，Map/List 原生结构，解析失败为 null）、header（请求头，键→首值）、
 * compId（当前登录租户ID，无登录为 null；单租户模式按平台口径回落默认公司）</p>
 * <p>执行方式：PreparedStatement 统一执行一次后按驱动结果分流——有结果集返回行列表，否则返回 affectedRows（真实生效）；
 * 超时取接口配置（秒），未配置按脚本场景默认</p>
 * <p>模板扫描/渲染/只读判定委托 {@link SqlTemplateRenderer}（与数据处理流共用同一口径）</p>
 */
@Component
@XSlf4j
public class DyApiSqlExecutor {
    /**
     * 单次返回行数默认上限（配置缺省时生效）
     */
    private static final long DEFAULT_MAX_ROWS = 10_000;
    /**
     * 匿名/非超管请求的单次返回行数上限
     */
    private static final long RESTRICTED_MAX_ROWS = 1_000;
    /**
     * 配置可调的行数硬上限（防止误配置成无限制）
     */
    private static final long HARD_MAX_ROWS = 100_000;
    /**
     * 结果集分批拉取条数
     */
    private static final int FETCH_SIZE = 500;

    @Inject
    private IConfigService configService;

    /**
     * 执行手写SQL接口
     *
     * @param dto    接口配置（script=SQL模板；dsName 空=默认数据源）
     * @param query  URL/表单参数（键→首值）
     * @param body   请求体原文，可为空
     * @param header 请求头（键→首值）
     * @return 产生结果集=结果行列表（列名取别名，Clob 归一化为字符串）；无结果集={"affectedRows": n}
     * @throws BusinessException 数据源不可用或 SQL 执行失败时抛出
     */
    public Object execute(SysDyApiDTO dto, Map<String, String> query, @Nullable String body, Map<String, String> header) {
        var client = requireClient(dto.getDsName());
        var dialect = resolveDialectOrNull(client);
        var syntax = SqlTemplateRenderer.syntaxOf(dialect);
        var rendered = SqlTemplateRenderer.render(dto.getScript(), buildContext(query, body, header), syntax);
        //只读判定：分类器逐条判定（fail-safe），不看首关键字
        AssertUtils.isTrue(SqlTemplateRenderer.isReadOnly(rendered.sql(), syntax), "手写SQL仅允许只读查询语句");
        var dataSource = client.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        AssertUtils.notNull(dataSource, "数据源不可用");
        try (var conn = dataSource.getConnection()) {
            var autoCommit = conn.getAutoCommit();
            var readOnly = conn.isReadOnly();
            try {
                beginReadOnly(conn, dialect);
                try (var stmt = conn.prepareStatement(rendered.sql())) {
                    stmt.setQueryTimeout(resolveTimeoutSeconds(dto.getTimeout()));
                    var maxRows = resolveMaxRows(client);
                    applyMaxRows(stmt, maxRows);
                    bindParams(stmt, rendered.params());
                    if (stmt.execute()) {
                        try (var rs = stmt.getResultSet()) {
                            return readRows(rs, maxRows);
                        }
                    }
                    return Map.of("affectedRows", Math.max(stmt.getUpdateCount(), 0));
                }
            } finally {
                restoreConnection(conn, autoCommit, readOnly);
            }
        } catch (SQLException e) {
            throw new BusinessException("SQL执行失败", e.getMessage());
        }
    }

    /**
     * 推算手写SQL接口的响应字段：以示例参数真实执行一次（最多取1行），读结果集元数据（0 行也可得列结构）
     *
     * @param dto    接口配置（script=SQL模板）
     * @param query  示例参数（URL/表单形态，键→首值）
     * @param body   示例请求体，可为空
     * @param header 示例请求头（键→首值）
     * @return 响应字段清单（列别名/类型/语义类型/注释）
     * @throws ArgumentException SQL 非查询语句时抛出
     * @throws BusinessException 数据源不可用或 SQL 执行失败时抛出
     */
    public List<DyApiField> inferFields(SysDyApiDTO dto, Map<String, String> query, @Nullable String body, Map<String, String> header) {
        var client = requireClient(dto.getDsName());
        var dialect = resolveDialectOrNull(client);
        var syntax = SqlTemplateRenderer.syntaxOf(dialect);
        var rendered = SqlTemplateRenderer.render(dto.getScript(), buildContext(query, body, header), syntax);
        AssertUtils.isTrue(SqlTemplateRenderer.isReadOnly(rendered.sql(), syntax), "仅只读查询语句支持推算响应字段");
        var dataSource = client.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        AssertUtils.notNull(dataSource, "数据源不可用");
        try (var conn = dataSource.getConnection()) {
            var autoCommit = conn.getAutoCommit();
            var readOnly = conn.isReadOnly();
            try {
                beginReadOnly(conn, dialect);
                try (var stmt = conn.prepareStatement(rendered.sql())) {
                    stmt.setQueryTimeout(resolveTimeoutSeconds(dto.getTimeout()));
                    stmt.setMaxRows(1);
                    bindParams(stmt, rendered.params());
                    try (var rs = stmt.executeQuery()) {
                        return readFields(rs, dialect);
                    }
                }
            } finally {
                restoreConnection(conn, autoCommit, readOnly);
            }
        } catch (SQLException e) {
            throw new BusinessException("SQL执行失败", e.getMessage());
        }
    }

    /**
     * 保存校验：数据源可用、SQL 非空且为只读查询语句、{{ }} 表达式逐个过安全校验、代码区域单语句（末尾单分号允许）
     *
     * @param dto 接口配置
     * @throws ArgumentException 校验不通过时抛出
     */
    public void validate(SysDyApiDTO dto) {
        var sql = dto.getScript();
        AssertUtils.notEmpty(sql, "SQL不能为空");
        var client = requireClient(dto.getDsName());
        var syntax = SqlTemplateRenderer.syntaxOf(resolveDialectOrNull(client));
        SqlTemplateRenderer.validateText(sql, syntax);
        //只读判定：保存期即拒绝写语句（分类器逐条判定，含 WITH 内 DML、SELECT INTO、FOR UPDATE 等隐藏写）
        AssertUtils.isTrue(SqlTemplateRenderer.isReadOnly(sql, syntax), "手写SQL仅允许只读查询语句");
    }

    /**
     * 构建 SnEL 求值上下文（手写SQL与数据处理流入口共用同一入参口径）
     *
     * @param query  URL/表单参数（键→首值）
     * @param body   请求体原文，可为空
     * @param header 请求头（键→首值）
     * @return 上下文变量：query/body/jsonBody/header/compId
     */
    public static Map<String, Object> buildContext(Map<String, String> query, @Nullable String body, Map<String, String> header) {
        //请求体 JSON 解析为原生 Map/List（SnEL 原生支持 Map 键访问与 List 索引）；解析失败保持 null
        Object jsonBody = null;
        if (StringUtils.isNotEmpty(body)) {
            try {
                jsonBody = JsonUtils.deserialize(body);
            } catch (Exception _) {
            }
        }
        var context = new LinkedHashMap<String, Object>();
        context.put("query", query);
        context.put("body", body);
        context.put("jsonBody", jsonBody);
        context.put("header", header);
        context.put("compId", AuthSupport.getCompId());
        return context;
    }

    /**
     * 解析接口配置的数据源客户端（空=默认数据源）
     *
     * @param dsName 数据源名称，可为空
     * @return 数据源对应的 EasyQueryClient
     * @throws ArgumentException 默认数据源未配置或指定数据源不存在/未启用时抛出
     */
    private static EasyQueryClient requireClient(@Nullable String dsName) {
        if (StringUtils.isEmpty(dsName)) {
            return DbUtils.getEasyQueryClientNotNull();
        }
        var client = DbUtils.getEasyQueryClient(dsName);
        AssertUtils.notNull(client, "数据源[" + dsName + "]不存在或未启用");
        return client;
    }

    /**
     * 解析查询超时秒数（接口配置优先，未配置按脚本场景默认；JDBC 不支持0=无限制，至少1秒）
     *
     * @param timeout 接口配置超时（秒），可为空
     * @return 超时秒数
     */
    private static int resolveTimeoutSeconds(@Nullable Integer timeout) {
        if (timeout != null && timeout > 0) {
            return timeout;
        }
        return (int) Math.max(1, ScriptScene.DYNAMIC_API.getTimeoutMs() / 1000);
    }

    /**
     * 解析单次返回行数上限：配置优先（缺失/非正数按默认10000），匿名与非超管请求下调至1000，
     * 且不超过数据源自身的 resultSizeLimit 与硬上限
     *
     * @param client 数据源客户端
     * @return 生效的行数上限
     */
    private int resolveMaxRows(EasyQueryClient client) {
        var configured = configService.getLong(ConfigKey.DY_API_MAX_ROWS);
        var limit = configured == null || configured <= 0 ? DEFAULT_MAX_ROWS : configured;
        var sourceLimit = client.getRuntimeContext().getQueryConfiguration().getEasyQueryOption().getResultSizeLimit();
        if (sourceLimit > 0) {
            limit = Math.min(limit, sourceLimit);
        }
        if (!isSuperAdminRequest()) {
            limit = Math.min(limit, RESTRICTED_MAX_ROWS);
        }
        return (int) Math.min(limit, HARD_MAX_ROWS);
    }

    /**
     * 当前请求是否为平台超管（未登录/权限快照缺失按否处理）
     *
     * @return true=超管
     */
    private static boolean isSuperAdminRequest() {
        try {
            return AuthSupport.getUserInfo() != null && AuthSupport.hasPerm("*");
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 设置结果集最大行数（多取一行用于判定是否超限）并按批拉取
     *
     * @param stmt    PreparedStatement
     * @param maxRows 生效行数上限
     * @throws SQLException 设置失败时抛出
     */
    private static void applyMaxRows(PreparedStatement stmt, int maxRows) throws SQLException {
        stmt.setMaxRows(maxRows + 1);
        stmt.setFetchSize(Math.min(maxRows + 1, FETCH_SIZE));
    }

    /**
     * 按占位符顺序绑定参数值（null 以 SQL NULL 绑定）
     *
     * @param stmt   PreparedStatement
     * @param params 参数值清单
     * @throws SQLException 绑定失败时抛出
     */
    private static void bindParams(PreparedStatement stmt, List<Object> params) throws SQLException {
        for (var i = 0; i < params.size(); i++) {
            var value = params.get(i);
            if (value == null) {
                stmt.setNull(i + 1, Types.NULL);
            } else {
                stmt.setObject(i + 1, value);
            }
        }
    }

    /**
     * 读取结果集为行列表（列名取别名 getColumnLabel，Clob 归一化为字符串）
     *
     * @param rs      结果集
     * @param maxRows 单次返回行数上限
     * @return 行列表（LinkedHashMap 保持列序；同名列后者覆盖前者）
     * @throws SQLException        读取失败时抛出
     * @throws BusinessException   结果行数超过上限时抛出（明确报错，不做静默截断）
     */
    private static List<Map<String, Object>> readRows(ResultSet rs, int maxRows) throws SQLException {
        var metaData = rs.getMetaData();
        var count = metaData.getColumnCount();
        var rows = new ArrayList<Map<String, Object>>();
        while (rs.next()) {
            if (rows.size() >= maxRows) {
                throw new BusinessException("查询结果超过单次上限 " + maxRows + " 条，请缩小查询条件或分页获取");
            }
            var row = new LinkedHashMap<String, Object>(count);
            for (var i = 1; i <= count; i++) {
                row.put(metaData.getColumnLabel(i), normalizeValue(rs.getObject(i)));
            }
            rows.add(row);
        }
        return rows;
    }

    /**
     * 由结果集元数据读取响应字段清单（不消费数据行，0 行也可得列结构）
     *
     * @param rs      结果集
     * @param dialect 数据库方言，可为 null（null 时语义类型映射留空）
     * @return 响应字段清单
     * @throws SQLException 读取元数据失败时抛出
     */
    private static List<DyApiField> readFields(ResultSet rs, @Nullable DynamicDatabase dialect) throws SQLException {
        var metaData = rs.getMetaData();
        var fields = new ArrayList<DyApiField>(metaData.getColumnCount());
        for (var i = 1; i <= metaData.getColumnCount(); i++) {
            var field = new DyApiField();
            field.setName(metaData.getColumnLabel(i));
            var typeName = metaData.getColumnTypeName(i);
            field.setType(typeName);
            var precision = metaData.getPrecision(i);
            var scale = metaData.getScale(i);
            var mapping = dialect == null ? null : PhysicalTypeMapper.map(dialect, typeName,
                    precision > 0 ? precision : null, scale > 0 ? scale : null);
            field.setKind(mapping == null ? null : mapping.kind());
            field.setComment("");
            fields.add(field);
        }
        return fields;
    }

    /**
     * 结果值归一化（Clob 直接序列化会异常，统一转字符串）
     *
     * @param value 结果值，可为 null
     * @return 归一化后的值
     */
    @Nullable
    private static Object normalizeValue(@Nullable Object value) {
        return value instanceof Clob clob ? DbUtils.clobToString(clob) : value;
    }

    /**
     * 由 easy-query 客户端解析数据库方言（识别失败返回 null，调用方把语义类型映射降级为空）
     *
     * @param client 数据源客户端
     * @return 方言；无法识别时为 null
     */
    @Nullable
    private static DynamicDatabase resolveDialectOrNull(EasyQueryClient client) {
        try {
            return DynamicDatabase.from(DbUtils.getDbType(client));
        } catch (RuntimeException e) {
            log.warn("[dyApi]无法识别数据源的数据库类型，响应字段类型映射降级: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 开启只读事务：连接置只读并（方言支持时）声明只读事务；SQL Server/未知方言仅依赖分类器与账号权限
     *
     * @param conn    数据库连接
     * @param dialect 数据库方言，可为 null
     * @throws SQLException 设置失败时抛出
     */
    private static void beginReadOnly(Connection conn, @Nullable DynamicDatabase dialect) throws SQLException {
        var readOnlyTx = dialect == null ? null : dialect.readOnlyTransactionSql();
        if (readOnlyTx == null) {
            return;
        }
        conn.setAutoCommit(false);
        conn.setReadOnly(true);
        try (var stmt = conn.createStatement()) {
            stmt.execute(readOnlyTx);
        }
    }

    /**
     * 恢复连接的事务与只读状态（回滚只读事务后还原，供连接池复用）
     *
     * @param conn       数据库连接
     * @param autoCommit 原自动提交状态
     * @param readOnly   原只读状态
     */
    private static void restoreConnection(Connection conn, boolean autoCommit, boolean readOnly) {
        try {
            conn.rollback();
        } catch (SQLException _) {
        }
        try {
            conn.setReadOnly(readOnly);
        } catch (SQLException _) {
        }
        try {
            conn.setAutoCommit(autoCommit);
        } catch (SQLException _) {
        }
    }
}
