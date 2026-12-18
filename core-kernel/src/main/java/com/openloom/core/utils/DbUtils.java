package com.openloom.core.utils;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.clickhouse.expression.ClickHouseExpressionFactory;
import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.basic.jdbc.tx.Transaction;
import com.easy.query.core.context.QueryRuntimeContext;
import com.easy.query.core.expression.sql.expression.factory.DefaultEasyExpressionFactory;
import com.easy.query.core.expression.sql.expression.factory.ExpressionFactory;
import com.easy.query.dameng.expression.DamengExpressionFactory;
import com.easy.query.db2.expression.DB2ExpressionFactory;
import com.easy.query.duckdb.expression.DuckDBSQLExpressionFactory;
import com.easy.query.gauss.db.expression.GaussDBExpressionFactory;
import com.easy.query.h2.expression.H2ExpressionFactory;
import com.easy.query.kingbase.es.expression.KingbaseESExpressionFactory;
import com.easy.query.mssql.expression.MsSQLExpressionFactory;
import com.easy.query.mssql.expression.MsSQLRowNumberExpressionFactory;
import com.easy.query.mysql.expression.MySQLExpressionFactory;
import com.easy.query.oracle.expression.OracleExpressionFactory;
import com.easy.query.pgsql.config.PgSQLDatabaseConfiguration;
import com.easy.query.solon.integration.DbManager;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.easy.query.sqlite.expression.SQLiteExpressionFactory;
import com.easy.query.tsdb.expression.TSDBExpressionFactory;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.TypeConvertException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.Convert;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.constant.ValidMsg;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;

import javax.sql.DataSource;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用于动态API的脚本中调用数据库查询数据
 */
public class DbUtils {
    private EasyEntityQuery easyQuery;
    private String sql = "";
    private String dbName = "默认数据源";
    private final List<Object> sqlArgs = new ArrayList<>();

    private DbUtils() {
    }

    /**
     * 以指定的数据连接名称返回本对象
     *
     * @param name 数据连接名称，为空则使用默认数据源
     * @return 本类的对象
     */
    @NonNull
    public static DbUtils db(@Nullable String name) {
        if (StringUtils.isEmpty(name)) {
            return db();
        }
        DbUtils db = new DbUtils();
        db.easyQuery = getEasyEntityQuery(name);
        db.dbName = name;
        return db;
    }

    /**
     * 以默认数据源返回本对象、
     */
    @NonNull
    public static DbUtils db() {
        DbUtils db = new DbUtils();
        db.easyQuery = getEasyEntityQuery();
        return db;
    }

    /**
     * 判断easy-query实体查询客户端对应的数据库类型
     *
     * @param db easy-query实体查询客户端
     * @return 数据库类型；无法识别时返回 {@link DatabaseEnum#UNKNOWN}
     */
    public static DatabaseEnum getDbType(EasyEntityQuery db) {
        AssertUtils.notNull(db, "参数不能为null");
        return resolveDbType(db.getRuntimeContext());
    }

    /**
     * 判断easy-query查询客户端对应的数据库类型（client 版重载，供 map 族等直接持 EasyQueryClient 的场景使用）
     *
     * @param db easy-query查询客户端
     * @return 数据库类型；无法识别时返回 {@link DatabaseEnum#UNKNOWN}
     */
    public static DatabaseEnum getDbType(EasyQueryClient db) {
        AssertUtils.notNull(db, "参数不能为null");
        return resolveDbType(db.getRuntimeContext());
    }

    /**
     * 由 easy-query 运行上下文识别数据库类型（识别依据为运行时的 ExpressionFactory 实现类型）
     *
     * @param runtimeContext easy-query 运行上下文
     * @return 数据库类型；无法识别时返回 {@link DatabaseEnum#UNKNOWN}
     */
    private static DatabaseEnum resolveDbType(QueryRuntimeContext runtimeContext) {
        var expressionFactory = runtimeContext.getService(ExpressionFactory.class);
        if (expressionFactory instanceof MySQLExpressionFactory) {
            return DatabaseEnum.MYSQL;
        } else if (expressionFactory instanceof PgSQLDatabaseConfiguration) {
            return DatabaseEnum.PGSQL;
        } else if (expressionFactory instanceof MsSQLRowNumberExpressionFactory) {
            return DatabaseEnum.MSSQL_ROW_NUMBER;
        } else if (expressionFactory instanceof H2ExpressionFactory) {
            return DatabaseEnum.H2;
        } else if (expressionFactory instanceof DamengExpressionFactory) {
            return DatabaseEnum.DAMENG;
        } else if (expressionFactory instanceof KingbaseESExpressionFactory) {
            return DatabaseEnum.KINGBASE_ES;
        } else if (expressionFactory instanceof MsSQLExpressionFactory) {
            return DatabaseEnum.MSSQL;
        } else if (expressionFactory instanceof OracleExpressionFactory) {
            return DatabaseEnum.ORACLE;
        } else if (expressionFactory instanceof SQLiteExpressionFactory) {
            return DatabaseEnum.SQLITE;
        } else if (expressionFactory instanceof ClickHouseExpressionFactory) {
            return DatabaseEnum.CLICKHOUSE;
        } else if (expressionFactory instanceof GaussDBExpressionFactory) {
            return DatabaseEnum.GAUSS_DB;
        } else if (expressionFactory instanceof DB2ExpressionFactory) {
            return DatabaseEnum.DB2;
        } else if (expressionFactory instanceof DuckDBSQLExpressionFactory) {
            return DatabaseEnum.DUCKDB;
        } else if (expressionFactory instanceof DefaultEasyExpressionFactory) {
            return DatabaseEnum.SQL92;
        } else if (expressionFactory instanceof TSDBExpressionFactory) {
            return DatabaseEnum.TSDB;
        }
        return DatabaseEnum.UNKNOWN;
    }

    /**
     * 手动开启默认数据源的事务
     *
     * @return 事务对象
     */
    @NonNull
    public static Transaction beginTransaction() {
        return beginTransaction(null);
    }

    /**
     * 手动指定数据源的事务
     *
     * @param name 数据源名称，为空则使用默认数据源
     * @return 事务对象
     */
    @NonNull
    public static Transaction beginTransaction(@Nullable String name) {
        var db = getEasyEntityQuery(name);
        AssertUtils.notNull(db, ValidMsg.DS_NAME_NOT_EXIST + ":" + name);
        return db.beginTransaction();
    }

    /**
     * 单行带参查询（返回map）
     *
     * @param sql  sql语句，参数占位使用{0} {1}之类的
     * @param args 参数
     * @return 查询后的结果
     */
    @Nullable
    public Map<String, Object> selectOne(@NonNull String sql, Object... args) {
        perParsingSql(sql, args);
        var result = easyQuery.sqlQueryMap(this.sql, sqlArgs);
        if (ListUtils.isNotEmpty(result)) {
            return result.getFirst();
        }
        return null;
    }

    /**
     * 单行带参查询（返回实体）
     *
     * @param sql   sql语句，参数占位使用{0} {1}之类的
     * @param clazz 实体类型
     * @param args  参数
     * @return 查询后的结果
     */
    @Nullable
    public <T> T selectOne(@NonNull String sql, @NonNull Class<T> clazz, Object... args) {
        perParsingSql(sql, args);
        List<T> result = easyQuery.sqlQuery(this.sql, clazz, sqlArgs);
        if (ListUtils.isNotEmpty(result)) {
            return result.getFirst();
        }
        return null;
    }

    /**
     * 多行带参查询（返回map列表）
     *
     * @param sql  sql查询，参数占位使用{0} {1}之类的
     * @param args 参数
     * @return 查询后的结果
     */
    @NonNull
    public List<Map<String, Object>> selectList(@NonNull String sql, Object... args) {
        perParsingSql(sql, args);
        return easyQuery.sqlQueryMap(this.sql, sqlArgs);
    }

    /**
     * 多行带参查询（返回实体列表）
     *
     * @param sql   sql查询，参数占位使用{0} {1}之类的
     * @param clazz 实体类型
     * @param args  参数
     * @return 查询后的结果
     */
    @NonNull
    public <T> List<T> selectList(@NonNull String sql, @NonNull Class<T> clazz, Object... args) {
        perParsingSql(sql, args);
        return easyQuery.sqlQuery(this.sql, clazz, sqlArgs);
    }

    /**
     * 带参执行sql代码（insert or update）
     *
     * @param sql  sql语句，参数占位使用{0} {1}之类的
     * @param args 参数
     * @return 影响的行数
     */
    public long execute(@NonNull String sql, Object... args) {
        perParsingSql(sql, args);
        return easyQuery.sqlExecute(this.sql, sqlArgs);
    }

    /**
     * 预处理sql及参数，jdbc的PreparedStatement中的占位符是?，参数与其一一对应，有时参数少，但是在SQL中需要重复使用，这样就要传很多参数
     * 比较繁琐，故设计了新的占位符，使用大括号包裹数字，从0开始，分别对应后面的参数，sql中可以重复使用，并且支持in后面直接占位符对应数组
     * 例：select * from table where a = {0} and b = {1} and c = {0} and d in {2}
     * 对于参数为数组的，会自动加小括号并为数组中的每个对象创建占位符
     *
     * @param sql  sql语句，参数占位使用{0} {1}之类的
     * @param args 参数
     */
    private void perParsingSql(@NonNull String sql, Object... args) {
        if (easyQuery == null) {
            throw new ArgumentException(ValidMsg.DS_NAME_NOT_EXIST + "[" + dbName + "]");
        }
        //本类实例可能被复用，先清空上次遗留的参数，避免参数累积
        sqlArgs.clear();
        //匹配SQL中包含的大括号中间带数字的内容，这个是占位符，需要用问号替代
        var regex = "\\{\\d+}";
        var p = Pattern.compile(regex);
        var matcher = p.matcher(sql);
        var newSql = new StringBuilder();
        int lastIndex = 0;
        var inLimit = inElementLimit();
        while (matcher.find()) {
            //sql拼接
            newSql.append(sql, lastIndex, matcher.start());
            lastIndex = matcher.end();
            //根据大括号中的数字，从参数列表中获取对应的参数
            var arg = getArg(matcher, args);
            //如果获取到的参数是数组类型，需要特殊处理
            //例：select * from table where column in {0}转换成select * from table where column in (?,?,?)
            if (Convert.isArray(arg)) {
                if (arg.getClass().isArray()) {
                    var arr = (Object[]) arg;
                    if (arr.length == 0) {
                        throw new ArgumentException("数组不应为空数组");
                    }
                    checkInElementLimit(inLimit, arr.length);
                    newSql.append("(");
                    for (int i = 0; i < arr.length; i++) {
                        if (i > 0) {
                            newSql.append(",");
                        }
                        newSql.append("?");
                        sqlArgs.add(arr[i]);
                    }
                    newSql.append(")");
                } else {
                    var arr = (Iterable<?>) arg;
                    var iterator = arr.iterator();
                    boolean first = true;
                    int count = 0;
                    newSql.append("(");
                    while (iterator.hasNext()) {
                        var obj = iterator.next();
                        checkInElementLimit(inLimit, ++count);
                        if (!first) {
                            newSql.append(",");
                        }
                        first = false;
                        newSql.append("?");
                        sqlArgs.add(obj);
                    }
                    if (first) {
                        throw new ArgumentException("数组不应为空数组");
                    }
                    newSql.append(")");
                }
            } else {
                //非数组则直接用?占位
                newSql.append("?");
                sqlArgs.add(arg);
            }
        }
        newSql.append(sql, lastIndex, sql.length());
        this.sql = newSql.toString();
    }

    /**
     * 当前数据源的 in 列表元素上限：Oracle/达梦为 1000（ORA-01795），其余方言不限制（返回 0）。
     * 方言识别失败时按不限制处理，避免把方言探测问题变成业务查询失败
     *
     * @return 元素上限；0=不限制
     */
    private int inElementLimit() {
        try {
            return DynamicDatabase.from(getDbType(easyQuery)).inListLimit();
        } catch (RuntimeException _) {
            return 0;
        }
    }

    /**
     * 校验 in 列表元素数未超出方言上限（超限时数据库报 ORA-01795，此处提前给出可行动的提示）
     *
     * @param limit 元素上限；0=不限制
     * @param count 当前元素数
     * @throws ArgumentException 超限时抛出
     */
    private static void checkInElementLimit(int limit, int count) {
        if (limit > 0 && count > limit) {
            throw new ArgumentException("in列表元素超过" + limit + "个，当前数据库不支持更多，请分批查询");
        }
    }

    /**
     * 根据占位符字符串（例：{0}）从参数列表中获取对应的参数
     */
    @Nullable
    private Object getArg(@NonNull Matcher matcher, Object... args) {
        //占位符字符串（例：{0}）
        var matchedStr = matcher.group();
        int index;
        try {
            //字符串转数字
            index = Integer.parseInt(matchedStr.substring(1, matchedStr.length() - 1));
        } catch (NumberFormatException e) {
            throw new TypeConvertException("无法将[" + matchedStr + "]转为Integer类型");
        }
        if (index >= args.length)
            throw new ArgumentException(String.format("SQL中有使用第[%1$s]个参数，而实际提供的仅有[%2$s]个", index + 1, args.length));
        if (index < 0)
            throw new ArgumentException("SQL中引用的参数的索引不能小于0！");
        return args[index];
    }

    /**
     * 获取默认数据源的EasyEntityQuery对象
     *
     * @return EasyEntityQuery对象
     */
    @NonNull
    public static EasyEntityQuery getEasyEntityQuery() {
        var easyEntityQuery = getEasyEntityQuery(null);
        AssertUtils.notNull(easyEntityQuery, "未配置默认数据源");
        return easyEntityQuery;
    }

    /**
     * 根据数据源名称获取指定数据源的EasyEntityQuery对象
     *
     * @param name 数据源名称
     * @return EasyEntityQuery对象
     */
    @Nullable
    public static EasyEntityQuery getEasyEntityQuery(@Nullable String name) {
        return getEasyQuery(name, EasyEntityQuery.class);
    }

    /**
     * 根据数据源名称获取指定数据源的EasyEntityQuery对象
     *
     * @param name 数据源名称
     * @return EasyEntityQuery对象
     */
    @NonNull
    public static EasyEntityQuery getEasyEntityQueryNotNull(@Nullable String name) {
        var easyEntityQuery = getEasyQuery(name, EasyEntityQuery.class);
        AssertUtils.notNull(easyEntityQuery, "未配置数据源[" + name + "]");
        return easyEntityQuery;
    }

    /**
     * 获取默认数据源的EasyQueryClient对象
     *
     * @return EasyQueryClient对象
     */
    @Nullable
    public static EasyQueryClient getEasyQueryClient() {
        return getEasyQueryClient(null);
    }

    /**
     * 获取默认数据源的EasyQueryClient对象
     *
     * @return EasyQueryClient对象
     */
    @NonNull
    public static EasyQueryClient getEasyQueryClientNotNull() {
        var easyQueryClient = getEasyQueryClient(null);
        AssertUtils.notNull(easyQueryClient, "未配置默认数据源");
        return easyQueryClient;
    }
    /**
     * 根据数据源名称获取指定数据源的EasyQueryClient对象
     *
     * @param name 数据源名称
     * @return EasyQueryClient对象
     */
    @Nullable
    public static EasyQueryClient getEasyQueryClient(@Nullable String name) {
        return getEasyQuery(name, EasyQueryClient.class);
    }

    /**
     * 异步获取默认数据源的EasyQueryQuery实例
     *
     * @param callback 回调函数
     */
    public static void getEasyEntityQueryAsync(@NonNull Consumer<EasyEntityQuery> callback) {
        getEasyEntityQueryAsync(null, callback);
    }

    /**
     * 异步获取指定数据源的EasyQueryQuery实例
     *
     * @param name     数据源名称
     * @param callback 回调函数
     */
    public static void getEasyEntityQueryAsync(@Nullable String name, @NonNull Consumer<EasyEntityQuery> callback) {
        getEasyQueryAsync(name, EasyEntityQuery.class, callback);
    }

    /**
     * 异步获取指定数据源的EasyQueryClient实例
     *
     * @param name     数据源名称
     * @param callback 回调函数
     */
    public static void getEasyQueryClientAsync(@Nullable String name, @NonNull Consumer<EasyQueryClient> callback) {
        getEasyQueryAsync(name, EasyQueryClient.class, callback);
    }

    @Nullable
    public static <T> T getEasyQuery(@Nullable String name, @NonNull Class<T> clazz) {
        if (StringUtils.isEmpty(name)) {
            //名称为空则获取默认数据源
            var wrap = Solon.context().getWrap(DataSource.class);
            if (wrap != null) {
                var holder = DbManager.get(wrap);
                if (holder != null) {
                    return holder.getClient(clazz);
                }
            }
            throw new ArgumentException(ValidMsg.DS_DEFAULT_NOT_EXIST);
        }
        var wrap = Solon.context().getWrap(name);
        if (wrap != null && wrap.raw() instanceof DataSource) {
            var holder = DbManager.get(wrap);
            if (holder != null) {
                return holder.getClient(clazz);
            }
        }
        return null;
    }

    /**
     * 读取 Clob 全文为字符串（map 查询/结果集直读路径的 Clob 归一化共用：Clob 直接序列化会异常）
     *
     * @param clob Clob 对象
     * @return 字符串内容
     * @throws ArgumentException JDBC 读取失败时抛出
     */
    public static String clobToString(Clob clob) {
        try {
            return clob.getSubString(1, (int) clob.length());
        } catch (SQLException e) {
            throw new ArgumentException("大文本列读取失败：" + e.getMessage());
        }
    }

    /**
     * 获取默认数据源的DataSource对象
     *
     * @return DataSource对象
     */
    @Nullable
    public static DataSource getDataSource() {
        return getDataSource(null);
    }

    /**
     * 根据数据源名称获取指定数据源的DataSource对象
     *
     * @param name 数据源名称
     * @return DataSource对象
     */
    @Nullable
    public static DataSource getDataSource(@Nullable String name) {
        if (StringUtils.isEmpty(name)) {
            var wrap = Solon.context().getWrap(DataSource.class);
            return wrap == null ? null : wrap.raw();
        } else {
            var wrap = Solon.context().getWrap(name);
            if (wrap != null && wrap.raw() instanceof DataSource) {
                return wrap.raw();
            }
            return null;
        }
    }

    private static <T> void getEasyQueryAsync(@Nullable String name, @NonNull Class<T> clazz, @NonNull Consumer<T> callback) {
        if (StringUtils.isEmpty(name)) {
            //名称为空则获取默认数据源
            Solon.context().getWrapAsync(DataSource.class, bw -> {
                if (bw != null) {
                    var holder = DbManager.get(bw);
                    if (holder != null) {
                        callback.accept(holder.getClient(clazz));
                        return;
                    }
                }
                callback.accept(null);
            });
        } else {
            Solon.context().getWrapAsync(name, bw -> {
                if (bw != null && bw.raw() instanceof DataSource) {
                    var holder = DbManager.get(bw);
                    if (holder != null) {
                        callback.accept(holder.getClient(clazz));
                        return;
                    }
                }
                callback.accept(null);
            });
        }
    }
}
