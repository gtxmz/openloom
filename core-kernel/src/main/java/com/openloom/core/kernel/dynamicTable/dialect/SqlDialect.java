package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.kernel.dynamicTable.IndexCapability;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.kernel.dynamicTable.VarcharLimit;
import com.openloom.core.utils.SqlTemplateRenderer;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Set;

/**
 * 数据库方言：一种数据库 = 一个实现类，由 {@link Dialects} 注册表按 {@link #supportedDbTypes()} 反查。
 * <p>方言判断只出现在实现类与注册表中；{@code DynamicDatabase} 保留枚举标识（常量名已落库，冻结），
 * 行为统一委托到这里。新增一种库只需新增一个实现类并声明 {@code supportedDbTypes()}，不改中心文件。</p>
 * <p>返回 null 的约定：DDL/查询在方言不支持该能力时返回 null，调用方据此跳过或改出人工迁移提示。</p>
 */
public interface SqlDialect {
    /**
     * 本实现负责的数据库类型（一个实现可覆盖同构的多个库）
     *
     * @return 数据库类型集合
     */
    Set<DynamicDatabase> supportedDbTypes();

    /**
     * 标识符引用（默认双引号，反引号/方括号方言覆盖）
     *
     * @param name 表名/列名等标识符
     * @return 加引用后的标识符
     */
    String quote(String name);

    /**
     * 字符串字面量转义（按方言处理反斜杠与单引号）
     *
     * @param text 原始文本
     * @return 转义后的文本
     */
    String escapeLiteral(String text);

    /**
     * 语义列类型 → 物理类型
     *
     * @param col 列定义
     * @return 物理类型字符串
     */
    String columnType(DynamicColumn col);

    /**
     * LONG_TEXT 的物理类型（STRING 超长降级时复用）
     *
     * @return 物理类型
     */
    String longTextType();

    /**
     * varchar 声明长度上限
     *
     * @return 上限描述
     */
    VarcharLimit varcharLimit();

    /**
     * 建表语句（含列 DEFAULT 与表/列注释）
     *
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @return 按执行顺序排列的语句列表（建表主语句在前，COMMENT ON 在后）
     */
    List<String> createTableSql(String table, @Nullable String tableComment, List<DynamicColumn> columns);

    /**
     * 补列语句
     *
     * @param table 物理表名
     * @param col   待新增的列定义
     * @return alter table 补列语句
     */
    String addColumnSql(String table, DynamicColumn col);

    /**
     * 补列后的列注释语句（独立 COMMENT ON 写法，幂等覆盖）
     *
     * @param table 物理表名
     * @param col   待新增的列定义
     * @return 注释语句；本方言无补列注释能力或列注释为空时返回 null
     */
    @Nullable String columnCommentSql(String table, DynamicColumn col);

    /**
     * 列改型语句
     *
     * @param table 物理表名
     * @param col   模型声明的列定义（目标状态）
     * @return 语句；方言不支持在线改型时返回 null
     */
    @Nullable String modifyColumnSql(String table, DynamicColumn col);

    /**
     * 仅在线的 NOT NULL 收紧语句
     *
     * @param table 物理表名
     * @param col   模型声明的列定义（isNotNull 须为 true）
     * @return 语句；方言不支持在线收紧时返回 null
     */
    @Nullable String setNotNullSql(String table, DynamicColumn col);

    /**
     * 补建主键语句
     *
     * @param table   物理表名
     * @param columns 主键列名（按主键顺序）
     * @return 语句；方言不支持在线补建主键时返回 null
     */
    @Nullable String addPrimaryKeySql(String table, List<String> columns);

    /**
     * 表改名语句
     *
     * @param table    原物理表名
     * @param newTable 新物理表名
     * @return 语句；方言不支持改名或新旧同名时返回 null
     */
    @Nullable String renameTableSql(String table, String newTable);

    /**
     * 表注释更新语句
     *
     * @param table   物理表名
     * @param comment 表注释
     * @return 语句；方言不支持表注释更新或注释为空时返回 null
     */
    @Nullable String alterTableCommentSql(String table, @Nullable String comment);

    /**
     * 建视图语句
     *
     * @param view      视图名
     * @param selectSql 权威 SELECT 语句
     * @return 语句列表；方言不支持视图时返回 null
     */
    @Nullable List<String> createViewSql(String view, String selectSql);

    /**
     * 删视图语句
     *
     * @param view 视图名
     * @return drop view 语句
     */
    String dropViewSql(String view);

    /**
     * 布尔真字面量
     *
     * @return 真值字面量
     */
    String booleanTrueLiteral();

    /**
     * 布尔假字面量
     *
     * @return 假值字面量
     */
    String booleanFalseLiteral();

    /**
     * 常量值 → SQL 字面量
     *
     * @param kind  字段语义类型
     * @param value 常量值
     * @return SQL 字面量
     */
    String sqlLiteral(DynamicColumnKind kind, @Nullable Object value);

    /**
     * 空值 SQL 表达式
     *
     * @param col 空值列的定义
     * @return SQL 表达式
     */
    String nullLiteral(DynamicColumn col);

    /**
     * 建索引语句
     *
     * @param table 物理表名
     * @param index 索引定义
     * @return 语句；方言不支持时返回 null
     */
    @Nullable String createIndexSql(String table, DynamicIndex index);

    /**
     * 索引注释语句（需在建索引之后执行）
     *
     * @param table 物理表名
     * @param index 索引定义
     * @return 注释语句；方言不支持或索引无备注时返回 null
     */
    @Nullable String indexCommentSql(String table, DynamicIndex index);

    /**
     * 删索引语句
     *
     * @param table     物理表名
     * @param indexName 索引名
     * @return 语句；方言不支持时返回 null
     */
    @Nullable String dropIndexSql(String table, String indexName);

    /**
     * 删索引语句是否需带表名（MySQL/SQL Server）
     *
     * @return true 表示需写成 {@code drop index 名 on 表}
     */
    boolean dropIndexRequiresTable();

    /**
     * 删列语句
     *
     * @param table  物理表名
     * @param column 待删除的列名
     * @return 语句；方言不支持删列时返回 null
     */
    @Nullable String dropColumnSql(String table, String column);

    /**
     * 列是否落为大对象类型（大对象列不能直接建索引）
     *
     * @param col 列定义
     * @return true=物理类型为大对象
     */
    boolean isLobColumn(DynamicColumn col);

    /**
     * 本方言的索引能力
     *
     * @return 索引能力
     */
    IndexCapability indexCapability();

    /**
     * 游标读取期间的快照是否天然稳定
     *
     * @return true=无需额外事务；false=需提升到可重复读
     */
    boolean cursorSnapshotStable();

    /**
     * 表是否存在查询
     *
     * @return 查询 SQL
     */
    String existsSql();

    /**
     * 列清单查询
     *
     * @return 查询 SQL
     */
    String listColumnsSql();

    /**
     * 列类型清单查询
     *
     * @return 查询 SQL；未实现手写查询返回 null（调用方回退 JDBC 元数据）
     */
    @Nullable String listColumnTypesSql();

    /**
     * 视图是否存在查询
     *
     * @return 查询 SQL
     */
    String viewExistsSql();

    /**
     * 物理表是否存在查询（排除视图）
     *
     * @return 查询 SQL
     */
    String tableExistsSql();

    /**
     * 索引清单查询
     *
     * @return 查询 SQL；未实现手写查询返回 null
     */
    @Nullable String listIndexesSql();

    /**
     * 表注释清单查询
     *
     * @return 查询 SQL；无表注释机制返回 null
     */
    @Nullable String tableCommentsSql();

    /**
     * in 列表元素上限（Oracle 族受 ORA-01795 限制为 1000）
     *
     * @return 元素上限；0=不限制
     */
    int inListLimit();

    /**
     * SQL 模板扫描语法（只放宽本方言特有的引号/注释形态）
     *
     * @return 扫描语法
     */
    SqlTemplateRenderer.ScanSyntax scanSyntax();

    /**
     * 日期物理列是否以文本落库
     *
     * @return true=DATE 按文本绑定
     */
    boolean dateAsText();

    /**
     * 日期时间物理列是否以文本落库
     *
     * @return true=DATETIME 按文本绑定
     */
    boolean datetimeAsText();

    /**
     * 时间物理列是否以文本落库
     *
     * @return true=TIME 按文本绑定
     */
    boolean timeAsText();

    /**
     * 分页 SQL 包装（rownum 双层 / offset fetch / limit offset）
     *
     * @param coreSql    不含分页子句的完整查询
     * @param projection Oracle 族外层投影（其余方言不使用）
     * @return 分页 SQL（占位符顺序与 {@link #appendPagingParams} 一致）
     */
    String pagedSql(String coreSql, String projection);

    /**
     * 按本方言分页语法绑定分页参数
     *
     * @param params 参数列表（原地追加）
     * @param offset 偏移量
     * @param limit  行数
     */
    void appendPagingParams(List<Object> params, long offset, int limit);

    /**
     * 只读事务声明语句
     *
     * @return 语句；方言不支持显式只读事务时返回 null
     */
    @Nullable String readOnlyTransactionSql();

    /**
     * SELECT 行数上限是否前置为 TOP（SQL Server）
     *
     * @return true=TOP 子句置于 select 之后
     */
    boolean topRowLimitSupported();

    /**
     * SELECT 行数上限后缀（fetch first / limit）
     *
     * @param limit 行数
     * @return 后缀子句
     */
    String rowLimitSuffix(int limit);

    /**
     * 驱动层抓取批量（MySQL Connector/J 以负值表示逐行流式）
     *
     * @param configured 配置的抓取批量
     * @return 驱动层抓取批量
     */
    int streamFetchSize(int configured);

    /**
     * 限定名拼装层级（catalog+schema / 单命名空间 / 仅 schema）
     *
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   表名（必填）
     * @return 限定名（逐段引用）
     */
    String qualifiedName(@Nullable String catalog, @Nullable String schema, String table);

    /**
     * 目录查询中的视图注释是否为固定占位值（MySQL 的 TABLE_COMMENT 为 VIEW）
     *
     * @return true=视图注释按无注释处理
     */
    boolean viewCommentIsPlaceholder();

    /**
     * 在线改型是否受默认约束阻塞（SQL Server 不能直接改带默认约束的列）
     *
     * @return true=需先删除默认约束
     */
    boolean modifyColumnRequiresDefaultDrop();

    /**
     * 物理类型 → 语义类型（方言私有类型与 JDBC 报告习惯）
     *
     * @param baseType 归一后的物理类型名（小写、已去精度段）
     * @param size     长度或精度，可为空
     * @param scale    标度，可为空
     * @return 映射结果；本方言无特例或类型不支持导入时返回 null（交通用表兜底）
     */
    PhysicalTypeMapper.@Nullable Mapping physicalType(String baseType, @Nullable Integer size,
                                                      @Nullable Integer scale);

    /**
     * 分页语法形态
     *
     * @return 分页形态
     */
    PagingStyle pagingStyle();

    /**
     * 未指定模式时的默认模式名（SQL Server 固定 dbo）
     *
     * @return 默认模式名；无默认模式返回 null
     */
    @Nullable String defaultSchema();

    /**
     * 目录名是否可直接充当命名空间前缀（MySQL/ClickHouse/TDengine 以目录表示库）
     *
     * @return true=目录名即命名空间
     */
    boolean catalogAsNamespace();

    /**
     * 是否支持独立 COMMENT ON（表/列注释）
     *
     * @return true=支持
     */
    boolean commentOnSupported();

    /**
     * 建表语句内联表注释
     *
     * @return true=表注释内联在 create table 尾部
     */
    boolean inlineTableComment();

    /**
     * 建表语句内联列注释
     *
     * @return true=列注释内联在列定义尾部
     */
    boolean inlineColumnComment();

    /**
     * 自增列片段（紧跟类型之后）
     *
     * @return 片段（含前导空格）；无此语法返回 null
     */
    @Nullable String identityClause();

    /**
     * 自增后缀是否写在列尾（MySQL AUTO_INCREMENT）
     *
     * @return true=列尾追加自增后缀
     */
    boolean autoIncrementSuffix();

    /**
     * 删外键是否使用 DROP FOREIGN KEY 关键字（MySQL）
     *
     * @return true=DROP FOREIGN KEY；false=DROP CONSTRAINT
     */
    boolean foreignKeyDropByKeyword();

    /**
     * 是否支持 ROWID 伪列定位行
     *
     * @return true=支持
     */
    boolean rowIdPseudoColumn();

    /**
     * 无主键表是否用 ROWID 伪列分页与回写定位
     *
     * @return true=用 ROWID 定位
     */
    boolean rowIdPaging();

    /**
     * 显式插入自增列前是否必须打开 IDENTITY_INSERT（SQL Server）
     *
     * @return true=需 SET IDENTITY_INSERT ON
     */
    boolean identityInsertRequired();

    /**
     * 是否优先使用逐行流式游标（MySQL Connector/J）
     *
     * @return true=流式读取
     */
    boolean rowStreamingPreferred();

    /**
     * 是否支持精确小数类型（TDengine 只有 double）
     *
     * @return true=有精确数值类型
     */
    boolean exactDecimalSupported();

    /**
     * 是否支持 upsert（新增或更新）
     *
     * @return true=支持
     */
    boolean upsertSupported();

    /**
     * 列类型全文（含显示宽度）是否取自目录的 column_type（MySQL）
     *
     * @return true=需按目录 column_type 补全类型文本
     */
    boolean columnTypeTextFromCatalog();
}
