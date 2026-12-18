package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 方言注册表：按 {@link SqlDialect#supportedDbTypes()} 反查实现，内置 12 个实现覆盖全部枚举常量。
 * <p>识别入口仍是 {@code DynamicDatabase.from(DatabaseEnum)}（枚举名已落库，冻结不动）；
 * 本表只负责「枚举 → 行为」。新增一种库只需新增一个实现类并在 {@link #builtinDialects()} 追加一行，
 * 或用 {@link #register(SqlDialect)} 在运行期覆盖（测试假方言走这里，不改本类常量）。</p>
 */
public final class Dialects {
    private static final Map<DynamicDatabase, SqlDialect> BUILTIN;
    private static final Map<DynamicDatabase, SqlDialect> OVERRIDES = new ConcurrentHashMap<>();

    static {
        var builtin = new EnumMap<DynamicDatabase, SqlDialect>(DynamicDatabase.class);
        for (var dialect : builtinDialects()) {
            dialect.supportedDbTypes().forEach(db -> builtin.put(db, dialect));
        }
        BUILTIN = Collections.unmodifiableMap(builtin);
    }

    private Dialects() {
    }

    /**
     * 内置方言实例清单（注册表与无容器兜底共用同一份定义）
     *
     * @return 方言实例
     */
    public static List<SqlDialect> builtinDialects() {
        return List.of(
                new MySqlDialect(),
                new OracleDialect(),
                new DamengDialect(),
                new PgFamilyDialect(),
                new SqlServerDialect(),
                new SqliteDialect(),
                new ClickHouseDialect(),
                new Db2Dialect(),
                new TdEngineDialect(),
                new H2Dialect(),
                new DuckDbDialect(),
                new Sql92Dialect());
    }

    /**
     * 取数据库类型对应的方言
     *
     * @param db 数据库类型
     * @return 方言；db 为 null 或未注册时返回 null
     */
    public static @Nullable SqlDialect of(@Nullable DynamicDatabase db) {
        if (db == null) {
            return null;
        }
        var override = OVERRIDES.get(db);
        return override != null ? override : BUILTIN.get(db);
    }

    /**
     * 运行期注册/覆盖方言（同一数据库类型以最后注册者为准）
     *
     * @param dialect 方言实现
     */
    public static void register(SqlDialect dialect) {
        dialect.supportedDbTypes().forEach(db -> OVERRIDES.put(db, dialect));
    }

    /**
     * 撤销本实现的覆盖注册（仅移除仍由本实现持有的条目）
     *
     * @param dialect 方言实现
     */
    public static void unregister(SqlDialect dialect) {
        dialect.supportedDbTypes().forEach(db -> OVERRIDES.remove(db, dialect));
    }

    /**
     * 内置方言是否覆盖全部枚举常量
     *
     * @return true=无缺口
     */
    public static boolean builtinCoversAll() {
        for (var db : DynamicDatabase.values()) {
            if (!BUILTIN.containsKey(db)) {
                return false;
            }
        }
        return true;
    }
}
