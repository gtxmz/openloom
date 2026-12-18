package com.openloom.core.kernel.dynamicTable;

import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.kernel.dynamicTable.dialect.Dialects;
import com.openloom.core.kernel.dynamicTable.dialect.PagingStyle;
import com.openloom.core.kernel.dynamicTable.dialect.SqlDialect;
import com.openloom.core.utils.SqlTemplateRenderer;

import java.util.List;

/**
 * 动态表数据库方言：列类型映射 + DDL 模板（建表/查存在/列清单/补列/表注释/删表/建删索引/查索引清单）
 * easy-query 的迁移模块对 H2/金仓/高斯/DB2/TDengine 无方言实现且不做跨库类型抽象，
 * 故 DDL 全部自生成；运行期查询/写入仍由 easy-query 按其方言配置处理
 * 已知限制：TDengine 要求首列为 TIMESTAMP（建表时自动将首个 DATETIME 列前置、忽略主键），
 * DECIMAL 在 TDengine 以 double 存储存在精度损失，TIME 在 Oracle/TDengine 无原生类型映射为 varchar(8)；
 * STRING 超过方言 varchar 上限时自动降级为 LONG_TEXT 对应物理类型（上限见 {@link #varcharLimit()}）
 */
public enum DynamicDatabase {
    MYSQL, ORACLE, POSTGRESQL, SQLSERVER, H2, SQLITE, CLICKHOUSE, DAMENG, KINGBASE, GAUSS, DUCKDB, DB2, TDENGINE,
    /**
     * ANSI 兜底（easy-query database=sql92 时的保守实现）
     */
    SQL92;

    /**
     * 由 easy-query 运行时探测到的数据库类型映射为本方言
     *
     * @param dbEnum easy-query 探测到的数据库类型
     * @return 对应的方言
     * @throws ArgumentException 数据库类型无法识别时抛出
     */
    public static DynamicDatabase from(DatabaseEnum dbEnum) {
        return switch (dbEnum) {
            case MYSQL -> MYSQL;
            case MSSQL, MSSQL_ROW_NUMBER -> SQLSERVER;
            case PGSQL -> POSTGRESQL;
            case H2 -> H2;
            case DAMENG -> DAMENG;
            case KINGBASE_ES -> KINGBASE;
            case ORACLE -> ORACLE;
            case SQLITE -> SQLITE;
            case CLICKHOUSE -> CLICKHOUSE;
            case GAUSS_DB -> GAUSS;
            case DB2 -> DB2;
            case DUCKDB -> DUCKDB;
            case TSDB -> TDENGINE;
            case SQL92 -> SQL92;
            default -> throw new ArgumentException("不支持的数据库类型[" + dbEnum + "]，无法生成动态表DDL");
        };
    }

    /**
     * 本枚举对应的方言实现（行为委托的单一入口；枚举只保留标识，行为见 {@code dialect} 包）
     *
     * @return 方言实现
     */
    public SqlDialect dialect() {
        return Dialects.of(this);
    }

    /**
     * 标识符引用：MySQL/ClickHouse/TDengine 用反引号，SQL Server 用方括号，其余用双引号
     * <p>标识符内部出现同类定界符时按 SQL 标准加倍转义（如 `a`b` → `a``b`）</p>
     *
     * @param name 表名/列名等标识符
     * @return 按方言加引用后的标识符
     */
    public String quote(String name) {
        return dialect().quote(name);
    }

    /**
     * 字符串字面量转义（不含引号）：单引号双写；MySQL 额外转义反斜杠
     *
     * @param text 原始文本
     * @return 转义后的文本
     */
    public String escapeLiteral(String text) {
        return dialect().escapeLiteral(text);
    }

    /**
     * 语义类型 → 物理类型（Oracle/达梦参考 easy-query 自带实体解析器的映射保持平台一致）
     * STRING 超过方言 varchar 上限时自动降级为 LONG_TEXT 对应物理类型
     *
     * @param col 列定义
     * @return 该方言下的物理列类型字符串
     */
    public String columnType(DynamicColumn col) {
        return dialect().columnType(col);
    }

    /**
     * LONG_TEXT 语义类型在本方言下的物理类型；STRING 超长降级时复用同一映射
     *
     * @return 物理类型字符串（如 clob/longtext/text）
     */
    public String longTextType() {
        return dialect().longTextType();
    }

    /**
     * 本方言 varchar 的最大声明长度与计量单位（DDL 超长降级与配置期长度校验共用）
     *
     * @return 上限描述；类型本身无长度限制的方言返回 maxLength=null
     */
    public VarcharLimit varcharLimit() {
        return dialect().varcharLimit();
    }

    /**
     * 表是否存在的查询
     *
     * @return 查询 SQL；表名以 ? 参数传入，返回 count（大于 0 表示存在）
     */
    public String existsSql() {
        return dialect().existsSql();
    }

    /**
     * 列清单查询
     *
     * @return 查询 SQL；表名以 ? 参数传入，返回列名列表
     */
    public String listColumnsSql() {
        return dialect().listColumnsSql();
    }

    /**
     * 列类型清单查询（「同步到数据库」列类型比对的现状读取，行模型：每列一行，固定返回5列：
     * column_name列名/type_name类型基本名/size长度或精度/scale标度/nullable可空性，读不到的 size/scale 为 null）
     * <p>现状读取必须走系统目录而非 JDBC {@code DatabaseMetaData#getColumns}：驱动元数据是翻译后的视角
     * （如 MySQL 默认 tinyInt1isBit 把 tinyint(1) 报成 BIT(1)），与库中真实 DDL 不一致会造成同步比对误报；
     * 系统目录返回库的真实类型定义，且 MySQL 取 column_type 而非 data_type——宽度段（tinyint(1)）
     * 只在 column_type 中保留，导入映射靠它区分布尔约定与真整数。返回 null 的方言由调用方回退 JDBC 元数据，
     * 兜底集合与 {@link #listIndexesSql()} 保持一致（H2 驱动 TYPE_NAME 无失真；
     * ClickHouse/TDengine/SQL92/DuckDB 既有架构即靠 JDBC 覆盖）</p>
     *
     * @return 查询 SQL；本方言未实现手写查询时返回 null
     */
    public String listColumnTypesSql() {
        return dialect().listColumnTypesSql();
    }

    /**
     * 建表语句（含列 DEFAULT 与表/列注释，注释策略：MySQL/CH/TDengine 内联，Oracle/DM/PG 族/DB2/H2/DuckDB 用独立 COMMENT ON，SQLite/MSSQL 不支持跳过；
     * 已存在表补列的注释策略见 {@link #addColumnSql(String, DynamicColumn)} 与 {@link #columnCommentSql(String, DynamicColumn)}）
     * ClickHouse 追加 MergeTree 引擎；TDengine 自动将首个 DATETIME 列前置且忽略主键，且列定义不支持 DEFAULT/NOT NULL（跳过）
     *
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @return 按执行顺序排列的语句列表（建表主语句在前，COMMENT ON 在后）
     */
    public List<String> createTableSql(String table, String tableComment, List<DynamicColumn> columns) {
        return dialect().createTableSql(table, tableComment, columns);
    }

    /**
     * 补列语句（Oracle/达梦用括号风格，SQL Server/Oracle 族无 COLUMN 关键字差异在此吸收）
     * NOT NULL 列须带 DEFAULT：H2/PG/Oracle 等方言对有存量行的表追加无默认值的 NOT NULL 列会直接报错，
     * 必填列由调用方按类型设置 DEFAULT 字面量；TDengine 补列不支持约束，忽略 NOT NULL/DEFAULT
     * <p>列注释随补列一并落地：MySQL/ClickHouse 内联 COMMENT，其余有注释能力的方言由
     * {@link #columnCommentSql(String, DynamicColumn)} 在补列后追加独立 COMMENT ON 语句</p>
     *
     * @param table 物理表名
     * @param col   待新增的列定义
     * @return alter table 补列语句
     */
    public String addColumnSql(String table, DynamicColumn col) {
        return dialect().addColumnSql(table, col);
    }

    /**
     * 补列后的列注释语句（独立 COMMENT ON 写法，幂等覆盖）
     * <p>覆盖方言与建表注释策略一致：Oracle/达梦/PG 族/DB2/H2/DuckDB；MySQL/ClickHouse 的内联注释已由
     * {@link #addColumnSql(String, DynamicColumn)} 随补列语句携带。SQL Server 的注释载体是 MS_Description
     * 扩展属性（建表与补列均未实现写入）、SQLite/SQL92 无列注释机制、TDengine 的 ALTER ADD COLUMN 不含
     * 注释选项，这些方言返回 null，由调用方跳过</p>
     *
     * @param table 物理表名
     * @param col   待新增的列定义
     * @return 注释语句；本方言无补列注释能力或列注释为空时返回 null
     */
    public String columnCommentSql(String table, DynamicColumn col) {
        return dialect().columnCommentSql(table, col);
    }

    /**
     * 列改型语句（同步比对发现物理列类型与模型声明不一致时，打印给管理员手动执行，本系统不做自动改型）
     * <p>MySQL 的 modify 是整列重定义，not null/default/comment 必须随语句重新声明，缺了会被重置；
     * Oracle/达梦的 modify 只改变出现的属性，缺省项保持原状；SQL Server 的 alter column 不能动默认约束
     * （列带默认值时须先删约束再改型，改型时必须显式给出 null/not null，否则列会被重置为可空）；
     * PG 族的 set not null/set default 是独立子句不随改型，这里只切类型；SQLite/TDengine/SQL92 无在线改型语法</p>
     *
     * @param table 物理表名
     * @param col   模型声明的列定义（目标状态）
     * @return 语句；方言不支持在线改型时返回 null，调用方改出人工迁移提示
     */
    public String modifyColumnSql(String table, DynamicColumn col) {
        return dialect().modifyColumnSql(table, col);
    }

    /**
     * 仅在线的 NOT NULL 收紧语句（模型字段由非必填改为必填时，把物理可空列收紧）
     * <p>调用方负责前置空值检查：存在 NULL 时执行必然失败，应先补齐数据；
     * MySQL 的 modify 是整列重定义，复用 {@link #modifyColumnSql}（not null/default/comment 一并声明）；
     * Oracle/达梦的 modify 只改出现的属性；SQL Server 带默认约束的列需先删约束；
     * DB2 执行后需 REORG 才对外生效；ClickHouse/SQLite/TDengine/SQL92 无在线加约束语法</p>
     *
     * @param table 物理表名
     * @param col   模型声明的列定义（isNotNull 须为 true）
     * @return 语句；方言不支持在线收紧时返回 null，调用方改出人工迁移提示
     */
    public String setNotNullSql(String table, DynamicColumn col) {
        return dialect().setNotNullSql(table, col);
    }

    /**
     * 补建主键语句（已存在的表在启动同步时补齐缺失主键）
     * <p>主键列须已存在且不允许重复/空值；SQLite 无 ADD PRIMARY KEY 只能重建表，
     * ClickHouse 主键即 ORDER BY，TDengine 不支持主键约束，均返回 null 交人工迁移</p>
     *
     * @param table   物理表名
     * @param columns 主键列名（按主键顺序）
     * @return 语句；方言不支持在线补建主键时返回 null，调用方改出人工迁移提示
     */
    public String addPrimaryKeySql(String table, List<String> columns) {
        return dialect().addPrimaryKeySql(table, columns);
    }

    /**
     * 表改名语句
     * <p>PostgreSQL/Oracle 等的 RENAME TO 只接收新表名（不能带 schema），表保持当前 schema；
     * SQL Server 走 sp_rename；ClickHouse 用 RENAME TABLE；TDengine/SQL92 无统一语法返回 null</p>
     *
     * @param table    原物理表名
     * @param newTable 新物理表名
     * @return 语句；方言不支持改名或新旧同名时返回 null
     */
    public String renameTableSql(String table, String newTable) {
        return dialect().renameTableSql(table, newTable);
    }

    /**
     * 表注释更新语句（已建表注释同步用）
     *
     * @param table   物理表名
     * @param comment 表注释
     * @return 语句；方言不支持表注释更新（SQL Server/SQLite/TDengine/SQL92）或注释为空时返回 null，调用方跳过
     */
    public String alterTableCommentSql(String table, String comment) {
        return dialect().alterTableCommentSql(table, comment);
    }

    /**
     * 删表语句
     *
     * @param table 物理表名
     * @return drop table 语句
     */
    public String dropTableSql(String table) {
        return "drop table " + quote(table);
    }

    /**
     * 视图是否存在的查询（只认视图，同名物理表不算；建视图/删视图与同名冲突判定用）
     * <p>TDengine 不支持视图，本查询实际不可达（{@link #createViewSql} 会直接报错）</p>
     *
     * @return 查询 SQL；视图名以 ? 参数传入，返回 count（大于 0 表示存在）
     */
    public String viewExistsSql() {
        return dialect().viewExistsSql();
    }

    /**
     * 物理表是否存在的查询（只认 BASE TABLE，视图不算存在；与 {@link #existsSql()} 的差别仅在排除视图，
     * 供建视图前判同名表冲突等需严格区分两者的场景，既有调用语义不受影响）
     *
     * @return 查询 SQL；表名以 ? 参数传入，返回 count（大于 0 表示存在）
     */
    public String tableExistsSql() {
        return dialect().tableExistsSql();
    }

    /**
     * 建视图语句（单条 create view；「替换」语义由调用方按 {@link #viewExistsSql()} 先删后建实现，
     * 规避 SQL Server 无 create or replace view、Oracle/DB2 无 if exists 的语法差异）
     *
     * @param view      视图名
     * @param selectSql 权威 SELECT 语句
     * @return 语句列表
     * @throws ArgumentException 方言不支持视图时抛出
     */
    public List<String> createViewSql(String view, String selectSql) {
        var statements = dialect().createViewSql(view, selectSql);
        if (statements == null) {
            throw new ArgumentException("方言[" + displayName() + "]不支持数据库视图");
        }
        return statements;
    }

    /**
     * 删视图语句
     *
     * @param view 视图名
     * @return drop view 语句
     */
    public String dropViewSql(String view) {
        return "drop view " + quote(view);
    }

    /**
     * 布尔真字面量（与 {@link #columnType} 的 BOOLEAN 物理映射同口径：tinyint/bit/smallint/number 族用 1，其余用 true）
     *
     * @return 真值字面量
     */
    public String booleanTrueLiteral() {
        return dialect().booleanTrueLiteral();
    }

    /**
     * 布尔假字面量（口径同 {@link #booleanTrueLiteral()}）
     *
     * @return 假值字面量
     */
    public String booleanFalseLiteral() {
        return dialect().booleanFalseLiteral();
    }

    /**
     * 常量值 → SQL 字面量（视图配置态的常量映射与过滤条件共用；无自由 SQL，数值先做格式校验再原样输出）
     * <p>日期时间在 Oracle/达梦走 ANSI 字面量（字符串→日期的隐式转换依赖 NLS 格式不可靠；
     * TIME 在这两种库物理上就是 varchar，仍走字符串字面量），其余方言按 ISO 文本字符串字面量输出由库隐式转换</p>
     *
     * @param kind  字段语义类型
     * @param value 常量值（JSON 反序列化结果：String/Number/Boolean）
     * @return SQL 字面量
     * @throws ArgumentException 值为空、数值格式非法或布尔值不可识别时抛出
     */
    public String sqlLiteral(DynamicColumnKind kind, Object value) {
        return dialect().sqlLiteral(kind, value);
    }

    /**
     * 空值 SQL 表达式（union 各分支类型推导兜底：Oracle/达梦/DB2/ClickHouse 的裸 NULL 无法参与类型推导
     * 或需显式类型，用 CAST 指定物理类型；其余方言裸 NULL 即可由对方分支类型收编）
     *
     * @param col 空值列的定义（name/kind/length/scale 参与物理类型翻译）
     * @return SQL 表达式
     */
    public String nullLiteral(DynamicColumn col) {
        return dialect().nullLiteral(col);
    }

    /**
     * 建索引语句（标准跨库模板；ClickHouse/TDengine 无通用二级索引语法返回 null，调用方跳过并告警）
     * MySQL 建索引时内联索引注释（无改注释的独立语法），其余方言的注释语句见 {@link #indexCommentSql}
     *
     * @param table 物理表名
     * @param index 索引定义
     * @return 语句；方言不支持时返回 null，调用方跳过
     */
    public String createIndexSql(String table, DynamicIndex index) {
        return dialect().createIndexSql(table, index);
    }

    /**
     * 索引注释语句（需在建索引之后执行）
     * MySQL 的注释在建索引时内联（见 {@link #createIndexSql}）；Oracle/达梦/PG 族/DB2/DuckDB 用独立 COMMENT ON；
     * 其余方言无原生索引注释语法（SQLServer 需扩展属性）返回 null，调用方跳过
     *
     * @param table 物理表名
     * @param index 索引定义
     * @return 注释语句；方言不支持或索引无备注时返回 null
     */
    public String indexCommentSql(String table, DynamicIndex index) {
        return dialect().indexCommentSql(table, index);
    }

    /**
     * 建索引 DDL 全集（建索引语句在前，索引注释语句在后，按序执行）
     *
     * @param table 物理表名
     * @param index 索引定义
     * @return 语句清单；方言不支持建索引时为空列表
     */
    public List<String> createIndexDdl(String table, DynamicIndex index) {
        var createSql = createIndexSql(table, index);
        if (createSql == null) {
            return List.of();
        }
        var commentSql = indexCommentSql(table, index);
        return commentSql == null ? List.of(createSql) : List.of(createSql, commentSql);
    }

    /**
     * 删索引语句（仅用于打印给管理员手动执行；MySQL/SQLServer 语法要求带表名，其余方言索引名在当前 schema 内唯一）
     *
     * @param table     物理表名
     * @param indexName 索引名
     * @return 语句；方言不支持时返回 null
     */
    public String dropIndexSql(String table, String indexName) {
        return dialect().dropIndexSql(table, indexName);
    }

    /**
     * 删列语句（结构差异页清理孤儿列时使用，属破坏性变更，调用方必须二次确认）
     * <p>SQLite 的 drop column 需要 3.35.0+，更早版本会直接报语法错误；
     * TDengine 的列一经创建不可删除、SQL92 无此语法，两者返回 null 交人工迁移</p>
     *
     * @param table  物理表名
     * @param column 待删除的列名
     * @return 语句；方言不支持删列时返回 null
     */
    public String dropColumnSql(String table, String column) {
        return dialect().dropColumnSql(table, column);
    }

    /**
     * 索引清单查询（行模型：每个索引的每一列一行，已排除主键索引；表名以 ? 参数传入）
     * 固定返回4列：index_name索引名/non_unique非唯一=1唯一=0/column_name列名/seq列序号(1起)，行序即索引内列序
     * <p>返回 null 不等于读不到索引现状：调用方会退回 JDBC {@code DatabaseMetaData.getIndexInfo} 兜底
     * （H2 2.x 重构过 INFORMATION_SCHEMA、DuckDB 的 duckdb_indexes() 不返回列清单，靠 JDBC 覆盖），
     * 只有 {@link #indexCapability()} 的 {@code metadataQueryable=false}（ClickHouse/TDengine）才真的无从比对</p>
     *
     * @return 查询 SQL；本方言未实现手写查询（H2/DuckDB/SQL92/ClickHouse/TDengine）时返回 null
     */
    public String listIndexesSql() {
        return dialect().listIndexesSql();
    }

    /**
     * 表注释清单查询（读表清单的注释以系统目录为准：驱动元数据的 REMARKS 在部分方言不可靠——MySQL 默认
     * 走 SHOW FULL TABLES 路径时 REMARKS 恒空、SQL Server 的 sp_tables 同为空载体——系统目录才是注释的
     * 真实读取途径；SQL Server 无原生注释语法，其表注释的标准载体是 MS_Description 扩展属性）
     * <p>固定返回2列：table_name表名/table_comment表注释；全量读取（读表清单场景一次性取全库表的注释，
     * 无需按表过滤），对象范围与驱动 {@code getTables(catalog, schema)} 同口径（各方言 schema 谓词沿用
     * {@link #existsSql()} 同款写法）；返回 null 的方言（无表注释机制的 SQLite/SQL92）由调用方回退
     * JDBC 元数据的 REMARKS 值</p>
     *
     * @return 查询 SQL；本方言无表注释机制时返回 null
     */
    public String tableCommentsSql() {
        return dialect().tableCommentsSql();
    }

    /**
     * 本方言的索引能力（判定与提示用的静态事实，不与数据库交互）
     * <p>{@code indexSupported} 必须与 {@link #createIndexSql} 的 null 分支保持一致：
     * 两处一旦漂移就会出现「声称不支持索引却生成了 SQL」或反之
     *
     * @return 索引能力
     */
    public IndexCapability indexCapability() {
        return dialect().indexCapability();
    }

    /**
     * 游标读取期间的快照是否天然稳定（语句级读一致性）。
     * <p>MySQL/Oracle/SQL Server 等方言的游标在单条 SELECT 执行期内看到的是语句开始时刻的一致视图，
     * 读取期间别人提交的增删改不会混入结果；PG 族与 DB2 在 READ COMMITTED 下每次 FETCH 重新取快照，
     * 必须把连接提升到可重复读才能得到自洽的导出视图（不重复、不遗漏）。
     * 本判定同时供 easy-query 游标与外部只读模型的原生 JDBC 取数使用，两处不得各写一套。</p>
     *
     * @return true=无需额外事务；false=需开启事务并提升到可重复读
     */
    public boolean cursorSnapshotStable() {
        return dialect().cursorSnapshotStable();
    }

    /**
     * 方言的展示名（前端提示与告警文案用，避免直接暴露枚举常量名）
     *
     * @return 展示名
     */
    public String displayName() {
        return switch (this) {
            case MYSQL -> "MySQL";
            case ORACLE -> "Oracle";
            case POSTGRESQL -> "PostgreSQL";
            case SQLSERVER -> "SQL Server";
            case H2 -> "H2";
            case SQLITE -> "SQLite";
            case CLICKHOUSE -> "ClickHouse";
            case DAMENG -> "达梦";
            case KINGBASE -> "人大金仓";
            case GAUSS -> "高斯DB";
            case DUCKDB -> "DuckDB";
            case DB2 -> "DB2";
            case TDENGINE -> "TDengine";
            case SQL92 -> "标准SQL(未识别库)";
        };
    }

    /**
     * 列在本方言下是否落为大对象类型（longtext/clob 等），大对象列建索引需指定前缀长度，本系统不支持
     * <p>判定口径与 {@link #columnType(DynamicColumn)} 的 STRING 超长降级一致：STRING 超过 {@link #varcharLimit()} 的上限
     * 时物理类型就是 {@code longTextType()}，两者必须同步修改。
     * 注意「走了长文本映射」不等于「是大对象」：SQLite/PG 族/DuckDB/SQL92 的长文本物理类型是普通 text，可直接建索引，
     * 其长度限制由 {@link IndexCapability#maxIndexKeyBytes()} 判定
     * <p>列以 dbType 写死物理类型时无法判定，一律放行（与引入本方法前的行为一致），由调用方自行确认
     *
     * @param col 列定义
     * @return true=物理类型为大对象，不能直接建索引
     */
    public boolean isLobColumn(DynamicColumn col) {
        return dialect().isLobColumn(col);
    }

    /**
     * in 列表元素上限（Oracle 族受 ORA-01795 限制为 1000）
     *
     * @return 元素上限；0=不限制
     */
    public int inListLimit() {
        return dialect().inListLimit();
    }

    /**
     * SQL 模板扫描语法（只放宽本方言特有的引号/注释形态）
     *
     * @return 扫描语法
     */
    public SqlTemplateRenderer.ScanSyntax scanSyntax() {
        return dialect().scanSyntax();
    }

    /**
     * 日期物理列是否以文本落库
     *
     * @return true=DATE 按文本绑定
     */
    public boolean dateAsText() {
        return dialect().dateAsText();
    }

    /**
     * 日期时间物理列是否以文本落库
     *
     * @return true=DATETIME 按文本绑定
     */
    public boolean datetimeAsText() {
        return dialect().datetimeAsText();
    }

    /**
     * 时间物理列是否以文本落库
     *
     * @return true=TIME 按文本绑定
     */
    public boolean timeAsText() {
        return dialect().timeAsText();
    }

    /**
     * 分页 SQL 包装（rownum 双层 / offset fetch / limit offset）
     *
     * @param coreSql    不含分页子句的完整查询
     * @param projection Oracle 族外层投影（其余方言不使用）
     * @return 分页 SQL（占位符顺序与 {@link #appendPagingParams} 一致）
     */
    public String pagedSql(String coreSql, String projection) {
        return dialect().pagedSql(coreSql, projection);
    }

    /**
     * 按本方言分页语法绑定分页参数
     *
     * @param params 参数列表（原地追加）
     * @param offset 偏移量
     * @param limit  行数
     */
    public void appendPagingParams(List<Object> params, long offset, int limit) {
        dialect().appendPagingParams(params, offset, limit);
    }

    /**
     * 只读事务声明语句
     *
     * @return 语句；方言不支持显式只读事务时返回 null
     */
    public String readOnlyTransactionSql() {
        return dialect().readOnlyTransactionSql();
    }

    /**
     * SELECT 行数上限是否前置为 TOP（SQL Server）
     *
     * @return true=TOP 子句置于 select 之后
     */
    public boolean topRowLimitSupported() {
        return dialect().topRowLimitSupported();
    }

    /**
     * SELECT 行数上限后缀（fetch first / limit）
     *
     * @param limit 行数
     * @return 后缀子句
     */
    public String rowLimitSuffix(int limit) {
        return dialect().rowLimitSuffix(limit);
    }

    /**
     * 驱动层抓取批量（MySQL Connector/J 以负值表示逐行流式）
     *
     * @param configured 配置的抓取批量
     * @return 驱动层抓取批量
     */
    public int streamFetchSize(int configured) {
        return dialect().streamFetchSize(configured);
    }

    /**
     * 限定名拼装层级（catalog+schema / 单命名空间 / 仅 schema）
     *
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   表名（必填）
     * @return 限定名（逐段引用）
     */
    public String qualifiedName(String catalog, String schema, String table) {
        return dialect().qualifiedName(catalog, schema, table);
    }

    /**
     * 目录查询中的视图注释是否为固定占位值（MySQL 的 TABLE_COMMENT 为 VIEW）
     *
     * @return true=视图注释按无注释处理
     */
    public boolean viewCommentIsPlaceholder() {
        return dialect().viewCommentIsPlaceholder();
    }

    /**
     * 在线改型是否受默认约束阻塞（SQL Server 不能直接改带默认约束的列）
     *
     * @return true=需先删除默认约束
     */
    public boolean modifyColumnRequiresDefaultDrop() {
        return dialect().modifyColumnRequiresDefaultDrop();
    }

    /**
     * 物理类型 → 语义类型（方言私有类型与 JDBC 报告习惯）
     *
     * @param baseType 归一后的物理类型名（小写、已去精度段）
     * @param size     长度或精度，可为空
     * @param scale    标度，可为空
     * @return 映射结果；本方言无特例或类型不支持导入时返回 null（交通用表兜底）
     */
    public PhysicalTypeMapper.Mapping physicalType(String baseType, Integer size, Integer scale) {
        return dialect().physicalType(baseType, size, scale);
    }

    /**
     * 分页语法形态（LIMIT_OFFSET / OFFSET_FETCH / ROWNUM）
     *
     * @return 本方言的分页形态
     */
    public PagingStyle pagingStyle() {
        return dialect().pagingStyle();
    }

    /**
     * 未指定 schema 时的默认命名空间（如 SQL Server 的 dbo）
     *
     * @return 默认 schema；无约定时为 null
     */
    public String defaultSchema() {
        return dialect().defaultSchema();
    }

    /**
     * catalog 是否充当命名空间（MySQL/CH/TDengine 的库名即 schema 层）
     *
     * @return true 表示 catalog 与 schema 合并为单层命名空间
     */
    public boolean catalogAsNamespace() {
        return dialect().catalogAsNamespace();
    }

    /**
     * 是否支持独立的 COMMENT ON 语句
     *
     * @return true 表示表/列注释通过 COMMENT ON 落库
     */
    public boolean commentOnSupported() {
        return dialect().commentOnSupported();
    }

    /**
     * 建表语句中是否内联表注释
     *
     * @return true 表示表注释内联在建表语句里
     */
    public boolean inlineTableComment() {
        return dialect().inlineTableComment();
    }

    /**
     * 建表语句中是否内联列注释
     *
     * @return true 表示列注释内联在列定义里
     */
    public boolean inlineColumnComment() {
        return dialect().inlineColumnComment();
    }

    /**
     * 自增列子句（含前导空格）
     *
     * @return 自增子句；本方言无声明式自增时为 null
     */
    public String identityClause() {
        return dialect().identityClause();
    }

    /**
     * 自增是否以内联后缀形式声明（如 MySQL 的 AUTO_INCREMENT）
     *
     * @return true 表示自增追加在列类型之后
     */
    public boolean autoIncrementSuffix() {
        return dialect().autoIncrementSuffix();
    }

    /**
     * 外键删除是否用 DROP FOREIGN KEY 语法
     *
     * @return true 表示外键以独立关键字删除；false 走 DROP CONSTRAINT
     */
    public boolean foreignKeyDropByKeyword() {
        return dialect().foreignKeyDropByKeyword();
    }

    /**
     * Oracle 族以 rowid 伪列定位行
     *
     * @return true 表示可用 rowid 作为行唯一标识
     */
    public boolean rowIdPseudoColumn() {
        return dialect().rowIdPseudoColumn();
    }

    /**
     * 数据编辑是否可用 rowid 分页取行
     *
     * @return true 表示编辑取行走 rowid 分页
     */
    public boolean rowIdPaging() {
        return dialect().rowIdPaging();
    }

    /**
     * 插入显式自增值时是否需要先开启 IDENTITY_INSERT（SQL Server）
     *
     * @return true 表示需显式开关 IDENTITY_INSERT
     */
    public boolean identityInsertRequired() {
        return dialect().identityInsertRequired();
    }

    /**
     * 是否优先用逐行流式读取
     *
     * @return true 表示该方言优先流式读取
     */
    public boolean rowStreamingPreferred() {
        return dialect().rowStreamingPreferred();
    }

    /**
     * 是否支持精确小数类型
     *
     * @return true 表示 decimal 语义可精确保存
     */
    public boolean exactDecimalSupported() {
        return dialect().exactDecimalSupported();
    }

    /**
     * 是否支持 upsert 语法
     *
     * @return true 表示可走方言 upsert
     */
    public boolean upsertSupported() {
        return dialect().upsertSupported();
    }

    /**
     * 列类型文本是否取自系统目录（而非驱动元数据）
     *
     * @return true 表示需从目录补全 typeText
     */
    public boolean columnTypeTextFromCatalog() {
        return dialect().columnTypeTextFromCatalog();
    }

    /**
     * 删索引语句是否需带表名（MySQL/SQL Server）
     *
     * @return true 表示需写成 drop index 名 on 表
     */
    public boolean dropIndexRequiresTable() {
        return dialect().dropIndexRequiresTable();
    }
}
