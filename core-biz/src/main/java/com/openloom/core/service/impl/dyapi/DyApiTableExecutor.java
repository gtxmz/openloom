package com.openloom.core.service.impl.dyapi;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiField;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;

import java.math.BigDecimal;
import java.sql.Clob;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 表绑定动态接口执行器：按绑定的数据源+表与 CRUD 操作类型执行增删改查（easy-query map 族，key=物理列名）
 * <p>列白名单：每次执行实时读取表列元数据，请求键非白名单列直接拒绝（表结构变更后重新保存接口即刷新）；
 * 内置列按存在性自动介入：id 列（新增自动生成雪花ID）、deleted 列（查询/详情过滤存活行、删除走逻辑删）、
 * 审计列 createTime/createBy/createIp/updateTime/updateBy/updateIp 按数据源 NameConversion 折算物理列名、存在才由系统填充；
 * 租户列显式配置才生效：查询/详情附加租户条件、新增自动填当前租户、按 id 的更新/删除附加租户条件防跨租户改写</p>
 * <p>LIST 保留键：pageNum（默认1）/pageSize（默认20上限100）/sortColumn/sortOrder（asc|desc，空=asc），
 * 其余键按列名等值过滤（忽略大小写，空值忽略）；无排序且存在 id 列时按 id 倒序保证分页稳定</p>
 */
@Component
@XSlf4j
public class DyApiTableExecutor {
    /**
     * LIST 分页默认每页条数
     */
    private static final int DEFAULT_PAGE_SIZE = 20;
    /**
     * LIST 分页每页条数上限
     */
    private static final int MAX_PAGE_SIZE = 100;
    /**
     * LIST 保留键（小写）：不作为列过滤条件
     */
    private static final Set<String> RESERVED_KEYS = Set.of("pagenum", "pagesize", "sortcolumn", "sortorder");
    /**
     * 审计列属性名全集（按数据源 NameConversion 折算为物理列名后与表列比对）
     */
    private static final List<String> AUDIT_PROPERTIES = List.of(Entity.Fields.createTime, Entity.Fields.createBy,
            Entity.Fields.createIp, Entity.Fields.updateTime, Entity.Fields.updateBy, Entity.Fields.updateIp);

    /**
     * 执行表绑定接口（请求参数为 URL/表单参数与请求体JSON合并结果，body 键覆盖同名 query 键）
     *
     * @param dto   接口配置（dsName/tableName/crudType/tenantColumn/responseFields 启用字段清单）
     * @param query URL/表单参数（键→首值）
     * @param body  请求体原文，可为空（以 { 开头时按 JSON 对象解析合并）
     * @return LIST=分页结果（{data, total}）；DETAIL=单行 Map（未命中为 null）；ADD/UPDATE/DELETE={"affectedRows": n}（ADD 含 id）
     * @throws ArgumentException 数据源不可用、配置不完整、请求键非法或值类型无效时抛出
     */
    public Object execute(SysDyApiDTO dto, Map<String, String> query, @Nullable String body) {
        var client = requireClient(dto.getDsName());
        var index = requireIndex(client, dto);
        var table = dto.getTableName();
        var checked = checkedLowerNames(dto.getResponseFields());
        return switch (dto.getCrudType()) {
            case LIST -> list(client, index, table, query, checked);
            case DETAIL -> detail(client, index, table, query, body, checked);
            case ADD -> add(client, index, table, query, body, checked);
            case UPDATE -> update(client, index, table, query, body, checked);
            case DELETE -> delete(dto.getDsName(), client, index, table, query, body);
        };
    }

    /**
     * 保存校验并按列元数据推算响应字段（表绑定静态推算，物理列名/类型/注释，不做数据库采样）
     *
     * @param dto 接口配置
     * @return 响应字段清单（列名/类型/语义类型/注释，按列序排列）
     * @throws ArgumentException 数据源不可用、表不存在、租户列不在表中或配置不完整时抛出
     */
    public List<DyApiField> validateAndInferFields(SysDyApiDTO dto) {
        var client = requireClient(dto.getDsName());
        var index = requireIndex(client, dto);
        return toFields(index);
    }

    /**
     * 保存校验并按前端勾选清单筛选响应字段（未传清单=保持全列；元数据以实时列元数据为准刷新）；
     * 新增/修改类接口自动剔除系统维护列（deleted/审计/租户，id 保留为强制包含）
     *
     * @param dto 接口配置（responseFields=前端勾选清单，可为空）
     * @return 启用字段清单（按表列序，元数据以实时列为准）
     * @throws ArgumentException 数据源不可用、表不存在、租户列不在表中、配置不完整、勾选列不在表列中、表存在 id 列而清单未含 id，
     *                           或绑定对象为视图且操作类型为新增/修改/删除时抛出
     */
    public List<DyApiField> validateAndFilterFields(SysDyApiDTO dto) {
        var client = requireClient(dto.getDsName());
        var index = requireIndex(client, dto);
        assertWritableTarget(dto);
        var fields = filterCheckedFields(toFields(index), dto.getResponseFields(),
                index.id() == null ? null : index.id().column().name(), dto.getTableName());
        if (dto.getCrudType() == DyApiCrudEnum.ADD || dto.getCrudType() == DyApiCrudEnum.UPDATE) {
            fields = dropWriteFixedFields(fields, index);
        }
        return fields;
    }

    /**
     * 列索引 → 全列响应字段清单（保持实时表列序，系统维护列带 managed 标记）
     *
     * @param index 列索引
     * @return 全列响应字段清单
     */
    static List<DyApiField> toFields(ColumnIndex index) {
        var fields = new ArrayList<DyApiField>(index.byLowerName().size());
        for (var info : index.byLowerName().values()) {
            var field = toField(info.column(), info.kind());
            field.setManaged(isManagedColumn(info, index));
            fields.add(field);
        }
        return fields;
    }

    /**
     * 表列元数据清单 → 响应字段清单（字段提示与响应字段推算共用口径：列名/物理类型/语义类型/注释）
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param columns 列元数据清单
     * @return 响应字段清单
     * @throws ArgumentException 数据源不存在或未启用时抛出
     */
    static List<DyApiField> toFields(@Nullable String dsName, List<PhysicalTableColumn> columns) {
        var client = requireClient(dsName);
        var dialect = resolveDialectOrNull(client);
        var managed = managedLowerNames(client.getRuntimeContext().getService(NameConversion.class));
        var fields = new ArrayList<DyApiField>(columns.size());
        for (var column : columns) {
            var field = toField(column, mapKind(dialect, column));
            field.setManaged(managed.contains(column.name().toLowerCase(Locale.ROOT)));
            fields.add(field);
        }
        return fields;
    }

    /**
     * 单个表列元数据 → 响应字段
     *
     * @param column 列元数据
     * @param kind   语义列类型，可为 null（方言无法识别）
     * @return 响应字段
     */
    private static DyApiField toField(PhysicalTableColumn column, @Nullable DynamicColumnKind kind) {
        var field = new DyApiField();
        field.setName(column.name());
        field.setType(column.typeName());
        field.setKind(kind);
        field.setComment(StringUtils.isNotEmpty(column.remarks()) ? column.remarks() : "");
        return field;
    }

    /**
     * 物理类型 → 语义列类型（方言无法识别时返回 null）
     *
     * @param dialect 数据库方言，可为 null
     * @param column  列元数据
     * @return 语义列类型；无法映射时为 null
     */
    @Nullable
    private static DynamicColumnKind mapKind(@Nullable DynamicDatabase dialect, PhysicalTableColumn column) {
        var mapping = dialect == null ? null : PhysicalTypeMapper.map(dialect, column.typeName(), column.size(), column.scale());
        return mapping == null ? null : mapping.kind();
    }

    /**
     * 分页列表查询：保留键外按列名等值过滤（过滤侧不受勾选限制）；返回列按勾选清单裁剪；无排序且存在 id 列时按 id 倒序
     *
     * @param client  数据源客户端
     * @param index   列索引（白名单/id/deleted/租户列）
     * @param table   物理表名
     * @param query   URL/表单参数
     * @param checked 勾选列名（小写）集合，空集=不裁剪返回列
     * @return 分页结果（行内 Clob 已归一化为字符串）
     */
    private EasyPageResult<Map<String, Object>> list(EasyQueryClient client, ColumnIndex index, String table, Map<String, String> query, Set<String> checked) {
        //保留键忽略大小写取值：URL 参数大小写写法不一
        var byLower = new HashMap<String, String>();
        query.forEach((k, v) -> byLower.put(k.toLowerCase(Locale.ROOT), v));
        var pageNum = parsePositiveInt("pageNum", byLower.get("pagenum"), 1);
        var pageSize = Math.min(parsePositiveInt("pageSize", byLower.get("pagesize"), DEFAULT_PAGE_SIZE), MAX_PAGE_SIZE);
        var sortColumn = byLower.get("sortcolumn");
        var filters = new ArrayList<FilterItem>();
        for (var entry : query.entrySet()) {
            if (RESERVED_KEYS.contains(entry.getKey().toLowerCase(Locale.ROOT)) || StringUtils.isEmpty(entry.getValue())) {
                continue;
            }
            var info = index.require(entry.getKey());
            filters.add(new FilterItem(info.column().name(), convertValue(info, entry.getValue())));
        }
        var queryable = client.mapQueryable().asTable(table).where(w -> {
            var p = w.getWherePredicate(0);
            if (index.deleted() != null) {
                p.eq(index.deleted().column().name(), logicAliveValue(index.deleted()));
            }
            if (index.tenant() != null) {
                p.eq(index.tenant().column().name(), toTenantValue(index.tenant(), requireCompId(index)));
            }
            for (var filter : filters) {
                p.eq(filter.column(), filter.value());
            }
        });
        var selectColumns = resolveSelectColumns(checked, index);
        if (ListUtils.isNotEmpty(selectColumns)) {
            queryable = queryable.select(s -> {
                var selector = s.getSelector(0);
                for (var column : selectColumns) {
                    selector.column(column);
                }
            });
        }
        if (StringUtils.isNotEmpty(sortColumn)) {
            var info = index.require(sortColumn);
            queryable = queryable.orderBy(o -> o.getOrderBy(0).column(info.column().name()), isAscending(byLower.get("sortorder")));
        } else if (index.id() != null) {
            queryable = queryable.orderBy(o -> o.getOrderBy(0).column(index.id().column().name()), false);
        }
        var result = queryable.toPageResult(pageNum, pageSize);
        if (ListUtils.isNotEmpty(result.getData())) {
            result.getData().forEach(DyApiTableExecutor::normalizeRow);
        }
        return result;
    }

    /**
     * 详情查询：id 必填，附加逻辑存活与租户条件；返回列按勾选清单裁剪；未命中返回 null
     *
     * @param client  数据源客户端
     * @param index   列索引
     * @param table   物理表名
     * @param query   URL/表单参数（与 body 合并取 id）
     * @param body    请求体原文，可为空
     * @param checked 勾选列名（小写）集合，空集=不裁剪返回列
     * @return 单行 Map；未命中为 null
     */
    @Nullable
    private Object detail(EasyQueryClient client, ColumnIndex index, String table, Map<String, String> query, @Nullable String body, Set<String> checked) {
        var idInfo = requireIdColumn(index, table);
        var data = mergeData(query, body);
        var idValue = convertValue(idInfo, extractIgnoreCase(data, idInfo.column().name()));
        AssertUtils.notNull(idValue, "参数[id]不能为空");
        var idColumn = idInfo.column().name();
        var queryable = client.mapQueryable().asTable(table).where(w -> {
            var p = w.getWherePredicate(0);
            p.eq(idColumn, idValue);
            if (index.deleted() != null) {
                p.eq(index.deleted().column().name(), logicAliveValue(index.deleted()));
            }
            if (index.tenant() != null) {
                p.eq(index.tenant().column().name(), toTenantValue(index.tenant(), requireCompId(index)));
            }
        });
        var selectColumns = resolveSelectColumns(checked, index);
        if (ListUtils.isNotEmpty(selectColumns)) {
            queryable = queryable.select(s -> {
                var selector = s.getSelector(0);
                for (var column : selectColumns) {
                    selector.column(column);
                }
            });
        }
        var row = queryable.limit(0, 1).firstOrNull();
        if (row != null) {
            normalizeRow(row);
        }
        return row;
    }

    /**
     * 新增：普通列须在勾选清单中（未勾选报"非法字段"），id 一律由系统生成（前端指定报错），租户/审计列忽略用户传值，系统补全 id/deleted/租户/create* 审计列
     *
     * @param client  数据源客户端
     * @param index   列索引
     * @param table   物理表名
     * @param query   URL/表单参数
     * @param body    请求体原文，可为空
     * @param checked 勾选列名（小写）集合，空集=不限制写入列
     * @return {"affectedRows": 1, "id": 新行id}（表无 id 列时无 id 键）
     */
    private Object add(EasyQueryClient client, ColumnIndex index, String table, Map<String, String> query, @Nullable String body, Set<String> checked) {
        var data = mergeData(query, body);
        var row = new LinkedHashMap<String, Object>();
        for (var entry : data.entrySet()) {
            var info = index.require(entry.getKey());
            AssertUtils.isTrue(isWriteAllowed(info, index, checked),
                    "非法字段[" + entry.getKey() + "]（未勾选，该接口不允许写入）");
            AssertUtils.isFalse(isSameColumn(info, index.id()), "参数[id]由系统生成，不允许指定");
            if (isSameColumn(info, index.tenant()) || index.auditByProperty().containsValue(info)) {
                continue;
            }
            row.put(info.column().name(), convertValue(info, entry.getValue()));
        }
        //id 列存在时由系统生成雪花ID（分布式ID生成权归服务端，前端指定已在循环内报错拒绝）
        if (index.id() != null) {
            row.put(index.id().column().name(), IdUtils.getId());
        }
        if (index.deleted() != null) {
            row.put(index.deleted().column().name(), logicAliveValue(index.deleted()));
        }
        if (index.tenant() != null) {
            row.put(index.tenant().column().name(), toTenantValue(index.tenant(), requireCompId(index)));
        }
        fillAudit(row, index, Entity.Fields.createTime, Entity.Fields.createBy, Entity.Fields.createIp);
        AssertUtils.isFalse(row.isEmpty(), "没有可写入的字段");
        if (client.mapInsertable(row).asTable(table).executeRows() == 0) {
            throw new InsertException();
        }
        var result = new LinkedHashMap<String, Object>(2);
        result.put("affectedRows", 1);
        if (index.id() != null) {
            result.put("id", row.get(index.id().column().name()));
        }
        return result;
    }

    /**
     * 更新：id 必填定位（附加租户条件防跨租户改写），普通列须在勾选清单中（未勾选报"非法字段"），deleted 不接受指定（报错），系统填 update* 审计列
     *
     * @param client  数据源客户端
     * @param index   列索引
     * @param table   物理表名
     * @param query   URL/表单参数
     * @param body    请求体原文，可为空
     * @param checked 勾选列名（小写）集合，空集=不限制写入列
     * @return {"affectedRows": n}
     */
    private Object update(EasyQueryClient client, ColumnIndex index, String table, Map<String, String> query, @Nullable String body, Set<String> checked) {
        var data = mergeData(query, body);
        var idInfo = requireIdColumn(index, table);
        var idValue = convertValue(idInfo, extractIgnoreCase(data, idInfo.column().name()));
        AssertUtils.notNull(idValue, "参数[id]不能为空");
        var row = new LinkedHashMap<String, Object>();
        for (var entry : data.entrySet()) {
            var info = index.require(entry.getKey());
            AssertUtils.isTrue(isWriteAllowed(info, index, checked),
                    "非法字段[" + entry.getKey() + "]（未勾选，该接口不允许写入）");
            AssertUtils.isFalse(isSameColumn(info, index.deleted()), "参数[deleted]不支持指定（由系统自动维护）");
            if (isSameColumn(info, idInfo) || isSameColumn(info, index.tenant()) || index.auditByProperty().containsValue(info)) {
                continue;
            }
            row.put(info.column().name(), convertValue(info, entry.getValue()));
        }
        AssertUtils.isFalse(row.isEmpty(), "没有需要更新的字段");
        fillAudit(row, index, Entity.Fields.updateTime, Entity.Fields.updateBy, Entity.Fields.updateIp);
        //mapUpdatable 的 SET=map 全部键除去 whereColumns 列，定位列的值须留在 map 中供 whereColumns 取值
        var whereColumns = new ArrayList<String>();
        whereColumns.add(idInfo.column().name());
        row.put(idInfo.column().name(), idValue);
        if (index.tenant() != null) {
            whereColumns.add(index.tenant().column().name());
            row.put(index.tenant().column().name(), toTenantValue(index.tenant(), requireCompId(index)));
        }
        var affected = client.mapUpdatable(row).whereColumns(whereColumns.toArray(String[]::new)).asTable(table).executeRows();
        return Map.of("affectedRows", affected);
    }

    /**
     * 删除：id 必填；有 deleted 列走逻辑删（幂等），否则物理删除（方言 quote 标识符 + {n} 值参数化）
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @param client 数据源客户端
     * @param index  列索引
     * @param table  物理表名
     * @param query  URL/表单参数
     * @param body   请求体原文，可为空
     * @return {"affectedRows": n}
     */
    private Object delete(@Nullable String dsName, EasyQueryClient client, ColumnIndex index, String table, Map<String, String> query, @Nullable String body) {
        var data = mergeData(query, body);
        var idInfo = requireIdColumn(index, table);
        var idValue = convertValue(idInfo, extractIgnoreCase(data, idInfo.column().name()));
        AssertUtils.notNull(idValue, "参数[id]不能为空");
        long affected;
        if (index.deleted() != null) {
            var row = new LinkedHashMap<String, Object>();
            row.put(index.deleted().column().name(), logicDeletedValue(index.deleted()));
            row.put(idInfo.column().name(), idValue);
            var whereColumns = new ArrayList<String>();
            whereColumns.add(idInfo.column().name());
            if (index.tenant() != null) {
                whereColumns.add(index.tenant().column().name());
                row.put(index.tenant().column().name(), toTenantValue(index.tenant(), requireCompId(index)));
            }
            affected = client.mapUpdatable(row).whereColumns(whereColumns.toArray(String[]::new)).asTable(table).executeRows();
        } else {
            var dialect = resolveDialect(client);
            var args = new ArrayList<Object>();
            args.add(idValue);
            var tenantColumn = index.tenant() == null ? null : index.tenant().column().name();
            if (tenantColumn != null) {
                args.add(toTenantValue(index.tenant(), requireCompId(index)));
            }
            affected = DbUtils.db(dsName).execute(deleteSql(dialect, table, idInfo.column().name(), tenantColumn),
                    args.toArray());
        }
        return Map.of("affectedRows", affected);
    }

    /**
     * 生成物理删除语句（标识符按方言引用，值以 {n} 占位由执行器参数化）
     *
     * @param dialect      数据库方言
     * @param table        物理表名
     * @param idColumn     主键列
     * @param tenantColumn 租户列，可为空
     * @return 删除语句
     */
    static String deleteSql(DynamicDatabase dialect, String table, String idColumn, @Nullable String tenantColumn) {
        var sql = new StringBuilder("delete from ").append(dialect.quote(table))
                .append(" where ").append(dialect.quote(idColumn)).append(" = {0}");
        if (tenantColumn != null) {
            sql.append(" and ").append(dialect.quote(tenantColumn)).append(" = {1}");
        }
        return sql.toString();
    }

    /**
     * 合并请求参数：URL/表单参数为基础，请求体为 JSON 对象时逐个覆盖同名键；非 JSON 形态请求体忽略
     *
     * @param query URL/表单参数
     * @param body  请求体原文，可为空
     * @return 合并后的参数 map
     * @throws ArgumentException 请求体以 { 开头但 JSON 解析失败或解析结果非对象时抛出
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> mergeData(Map<String, String> query, @Nullable String body) {
        var data = new LinkedHashMap<String, Object>(query);
        if (StringUtils.isEmpty(body)) {
            return data;
        }
        var trimmed = body.trim();
        if (!trimmed.startsWith("{")) {
            return data;
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(trimmed);
        } catch (Exception e) {
            throw new ArgumentException("请求体JSON解析失败：" + e.getMessage());
        }
        AssertUtils.isTrue(parsed instanceof Map, "表绑定接口的请求体必须是JSON对象");
        data.putAll((Map<String, Object>) parsed);
        return data;
    }

    /**
     * 从参数 map 中按列名忽略大小写取值（请求键大小写写法不一）
     *
     * @param data 参数 map
     * @param key  列名
     * @return 匹配到的值；未命中为 null
     */
    @Nullable
    static Object extractIgnoreCase(Map<String, Object> data, String key) {
        for (var entry : data.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * 请求值按列语义类型转换（JSON 原生值原样通过；字符串按列类型转 Long/BigDecimal/Boolean/日期时间，语义类型未知原样保留）
     *
     * @param info  列信息（语义类型）
     * @param value 请求值，可为 null
     * @return 转换后的值
     * @throws ArgumentException 字符串无法按列语义类型转换时抛出
     */
    @Nullable
    static Object convertValue(ColumnInfo info, @Nullable Object value) {
        if (value == null || info.kind() == null || !(value instanceof String text)) {
            return value;
        }
        try {
            return switch (info.kind()) {
                case ID, INT -> Long.valueOf(text.trim());
                case DECIMAL -> new BigDecimal(text.trim());
                case BOOLEAN -> parseBoolean(info, text);
                case DATE -> LocalDate.parse(text.trim());
                case TIME -> LocalTime.parse(text.trim());
                case DATETIME -> parseDateTime(info, text.trim());
                case STRING, LONG_TEXT, AUTO -> text;
            };
        } catch (NumberFormatException e) {
            throw new ArgumentException("字段[" + info.column().name() + "]的值[" + text + "]不是有效的数字");
        } catch (DateTimeParseException e) {
            throw new ArgumentException("字段[" + info.column().name() + "]的值[" + text + "]不是有效的日期时间格式");
        }
    }

    /**
     * 布尔文本解析（true/1/yes/y 与 false/0/no/n，忽略大小写）
     *
     * @param info 列信息（异常信息用）
     * @param text 文本值
     * @return 布尔值
     * @throws ArgumentException 文本不是有效布尔形态时抛出
     */
    private static Boolean parseBoolean(ColumnInfo info, String text) {
        var compact = text.trim();
        if ("true".equalsIgnoreCase(compact) || "1".equals(compact) || "yes".equalsIgnoreCase(compact) || "y".equalsIgnoreCase(compact)) {
            return true;
        }
        if ("false".equalsIgnoreCase(compact) || "0".equals(compact) || "no".equalsIgnoreCase(compact) || "n".equalsIgnoreCase(compact)) {
            return false;
        }
        throw new ArgumentException("字段[" + info.column().name() + "]的值[" + text + "]不是有效的布尔值（true/false）");
    }

    /**
     * 日期时间文本解析（ISO 形态 → 空格分隔形态 → 纯日期按当日零点）
     *
     * @param info 列信息（异常信息用）
     * @param text 文本值（已 trim）
     * @return 日期时间
     * @throws ArgumentException 文本不是有效日期时间形态时抛出
     */
    private static LocalDateTime parseDateTime(ColumnInfo info, String text) {
        try {
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException _) {
        }
        try {
            return LocalDateTime.parse(text.replace(' ', 'T'));
        } catch (DateTimeParseException _) {
        }
        try {
            return LocalDate.parse(text).atStartOfDay();
        } catch (DateTimeParseException e) {
            throw new ArgumentException("字段[" + info.column().name() + "]的值[" + text + "]不是有效的日期时间格式");
        }
    }

    /**
     * 系统填充审计列（列在表中存在才填，按数据源 NameConversion 折算物理列名）
     *
     * @param row          写入行（原地填充）
     * @param index        列索引
     * @param timeProperty 时间属性名（createTime 或 updateTime）
     * @param byProperty   人属性名（createBy 或 updateBy）
     * @param ipProperty   IP 属性名（createIp 或 updateIp）
     */
    private static void fillAudit(Map<String, Object> row, ColumnIndex index, String timeProperty, String byProperty, String ipProperty) {
        var time = index.auditByProperty().get(timeProperty);
        if (time != null) {
            row.put(time.column().name(), LocalDateTime.now());
        }
        var by = index.auditByProperty().get(byProperty);
        if (by != null) {
            row.put(by.column().name(), AuthSupport.getLoginId());
        }
        var ip = index.auditByProperty().get(ipProperty);
        if (ip != null) {
            row.put(ip.column().name(), ContextUtils.getIp());
        }
    }

    /**
     * 逻辑存活值（deleted 过滤条件用；布尔列 false，其余 0）
     *
     * @param deleted deleted 列信息
     * @return 存活判定值
     */
    static Object logicAliveValue(ColumnInfo deleted) {
        return deleted.kind() == DynamicColumnKind.BOOLEAN ? false : 0;
    }

    /**
     * 逻辑删除值（deleted 写入用；布尔列 true，其余 1）
     *
     * @param deleted deleted 列信息
     * @return 已删除判定值
     */
    static Object logicDeletedValue(ColumnInfo deleted) {
        return deleted.kind() == DynamicColumnKind.BOOLEAN ? true : 1;
    }

    /**
     * 租户列比较值（字符串体系列转字符串，防 PG/达梦 varchar 列绑 Long 报错）
     *
     * @param tenant 租户列信息
     * @param compId 当前租户ID
     * @return 租户列比较值
     */
    static Object toTenantValue(ColumnInfo tenant, Long compId) {
        return tenant.kind() == DynamicColumnKind.STRING || tenant.kind() == DynamicColumnKind.LONG_TEXT
                ? String.valueOf(compId) : compId;
    }

    /**
     * 解析当前登录租户ID（配置了租户列的接口必需，未登录时报错而非放行）
     *
     * @param index 列索引（租户列非空）
     * @return 当前租户ID
     * @throws ArgumentException 当前请求无法确定租户时抛出
     */
    private static Long requireCompId(ColumnIndex index) {
        var compId = AuthSupport.getCompId();
        AssertUtils.notNull(compId, "接口已配置租户列[" + index.tenant().column().name() + "]，当前请求无法确定租户（未登录）");
        return compId;
    }

    /**
     * 判断两个列信息是否指向同一列（忽略大小写）
     *
     * @param info 列信息
     * @param other 列信息，可为 null
     * @return true=同一列
     */
    private static boolean isSameColumn(ColumnInfo info, @Nullable ColumnInfo other) {
        return other != null && info.column().name().equalsIgnoreCase(other.column().name());
    }

    /**
     * 解析接口绑定的表列索引（每次执行实时读取列元数据做白名单），并校验配置完整性
     * <p>租户列未显式配置时按平台标准列 comp_id 自动推导：表带该列即视为多租户表，
     * 查询/写入自动附加当前租户条件，避免配置缺失时静默全表跨租户读写</p>
     *
     * @param client 数据源客户端
     * @param dto    接口配置
     * @return 列索引
     * @throws ArgumentException 配置不完整、表不存在或租户列不在表中时抛出
     */
    private static ColumnIndex requireIndex(EasyQueryClient client, SysDyApiDTO dto) {
        AssertUtils.notEmpty(dto.getTableName(), "绑定的数据库表名不能为空");
        AssertUtils.notNull(dto.getCrudType(), "操作类型不能为空");
        var columns = DynamicTableFacade.importColumns(dto.getDsName(), dto.getTableName());
        var index = ColumnIndex.of(client, columns, dto.getTenantColumn());
        if (StringUtils.isNotEmpty(dto.getTenantColumn())) {
            AssertUtils.isTrue(index.tenant() != null,
                    "租户列[" + dto.getTenantColumn() + "]不在表[" + dto.getTableName() + "]的列中");
            return index;
        }
        var standard = index.find(BizDesignFieldConstants.COMPANY_FIELD.fieldKey());
        if (standard == null) {
            return index;
        }
        return new ColumnIndex(index.byLowerName(), index.auditByProperty(),
                index.id(), index.deleted(), standard);
    }

    /**
     * 校验写入目标合法：数据库视图只读，仅允许列表查询/详情查询
     *
     * @param dto 接口配置
     * @throws ArgumentException 绑定对象为视图且操作类型为新增/修改/删除时抛出
     */
    private static void assertWritableTarget(SysDyApiDTO dto) {
        var crudType = dto.getCrudType();
        if (crudType != DyApiCrudEnum.ADD && crudType != DyApiCrudEnum.UPDATE && crudType != DyApiCrudEnum.DELETE) {
            return;
        }
        AssertUtils.isFalse(DynamicTableFacade.isView(dto.getDsName(), dto.getTableName()),
                "表[" + dto.getTableName() + "]是数据库视图，仅支持列表查询/详情操作，不支持新增/修改/删除");
    }

    /**
     * 定位必须存在的 id 列（DETAIL/UPDATE/DELETE 按 id 操作）
     *
     * @param index 列索引
     * @param table 物理表名
     * @return id 列信息
     * @throws ArgumentException 表中不存在 id 列时抛出
     */
    private static ColumnInfo requireIdColumn(ColumnIndex index, String table) {
        var idInfo = index.id();
        AssertUtils.notNull(idInfo, "绑定的表[" + table + "]不存在id列，无法执行该操作");
        return idInfo;
    }

    /**
     * 解析接口配置的数据源客户端（空=默认数据源）
     *
     * @param dsName 数据源名称，可为空
     * @return 数据源客户端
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
     * 由数据源客户端解析数据库方言（识别失败直接报错：物理删除语句的标识符引用依赖方言）
     *
     * @param client 数据源客户端
     * @return 数据库方言
     */
    private static DynamicDatabase resolveDialect(EasyQueryClient client) {
        return DynamicDatabase.from(DbUtils.getDbType(client));
    }

    /**
     * 由数据源客户端解析数据库方言（识别失败返回 null，语义类型映射降级留空）
     *
     * @param client 数据源客户端
     * @return 方言；无法识别时为 null
     */
    @Nullable
    private static DynamicDatabase resolveDialectOrNull(EasyQueryClient client) {
        try {
            return resolveDialect(client);
        } catch (RuntimeException e) {
            log.warn("[dyApi]无法识别数据源的数据库类型，物理类型映射降级: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 排序方向解析（空=升序；仅接受 asc/desc）
     *
     * @param sortOrder 排序方向，可为空
     * @return true=升序
     * @throws ArgumentException 排序方向非 asc/desc 时抛出
     */
    static boolean isAscending(@Nullable String sortOrder) {
        if (StringUtils.isEmpty(sortOrder) || "asc".equalsIgnoreCase(sortOrder)) {
            return true;
        }
        if ("desc".equalsIgnoreCase(sortOrder)) {
            return false;
        }
        throw new ArgumentException("排序方向[" + sortOrder + "]无效（asc/desc）");
    }

    /**
     * 分页参数解析（空=默认值；非法或小于1归为下限值1）
     *
     * @param key          参数名（异常信息用）
     * @param value        参数值，可为空
     * @param defaultValue 空值时的默认值
     * @return 解析结果（至少为1）
     * @throws ArgumentException 值不是有效整数时抛出
     */
    static int parsePositiveInt(String key, @Nullable String value, int defaultValue) {
        if (StringUtils.isEmpty(value)) {
            return defaultValue;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new ArgumentException("参数[" + key + "]的值[" + value + "]不是有效的整数");
        }
        return Math.max(parsed, 1);
    }

    /**
     * Clob 大文本列（H2/Oracle/达梦/DB2 的 clob/text 映射）在 map 查询中经 getObject 返回 Clob 对象而非 String，统一转为字符串
     *
     * @param row map 查询的一行结果，原地归一化
     */
    private static void normalizeRow(Map<String, Object> row) {
        row.replaceAll((_, v) -> v instanceof Clob clob ? DbUtils.clobToString(clob) : v);
    }

    /**
     * 响应字段清单 → 勾选列名（小写）集合
     *
     * @param fields 启用字段清单，可为 null（null/空=未启用裁剪）
     * @return 列名（小写）集合；未传清单时为空集
     */
    static Set<String> checkedLowerNames(@Nullable List<DyApiField> fields) {
        var names = new LinkedHashSet<String>();
        if (ListUtils.isNotEmpty(fields)) {
            for (var field : fields) {
                if (StringUtils.isNotEmpty(field.getName())) {
                    names.add(field.getName().toLowerCase(Locale.ROOT));
                }
            }
        }
        return names;
    }

    /**
     * 按勾选清单解算 SELECT 返回列：保持表列序取交集（表已不存在的勾选列静默剔除），表有 id 列而未勾选时按列序补入
     *
     * @param checked 勾选列名（小写）集合，空集=不裁剪
     * @param index   列索引
     * @return SELECT 列名清单（物理列名、表列序）；空清单=不裁剪返回列
     */
    static List<String> resolveSelectColumns(Set<String> checked, ColumnIndex index) {
        if (checked.isEmpty()) {
            return List.of();
        }
        var idLower = index.id() == null ? null : index.id().column().name().toLowerCase(Locale.ROOT);
        var columns = new LinkedHashSet<String>();
        for (var entry : index.byLowerName().entrySet()) {
            if (checked.contains(entry.getKey()) || entry.getKey().equals(idLower)) {
                columns.add(entry.getValue().column().name());
            }
        }
        return new ArrayList<>(columns);
    }

    /**
     * 写入列是否允许：系统列（id/deleted/租户/审计）恒放行；未传勾选清单（空集）恒放行；普通列须在勾选清单中
     *
     * @param info    目标列
     * @param index   列索引
     * @param checked 勾选列名（小写）集合，空集=不限制
     * @return 允许写入为 true
     */
    static boolean isWriteAllowed(ColumnInfo info, ColumnIndex index, Set<String> checked) {
        if (checked.isEmpty()) {
            return true;
        }
        if (isSameColumn(info, index.id()) || isSameColumn(info, index.deleted())
                || isSameColumn(info, index.tenant()) || index.auditByProperty().containsValue(info)) {
            return true;
        }
        return checked.contains(info.column().name().toLowerCase(Locale.ROOT));
    }

    /**
     * 列是否由系统自动维护的写入列（id/deleted/审计列；表结构级判定，与接口配置无关）
     *
     * @param info  列信息
     * @param index 列索引
     * @return true=系统自动维护列（新增/修改接口配置时不可勾选）
     */
    static boolean isManagedColumn(ColumnInfo info, ColumnIndex index) {
        return isSameColumn(info, index.id()) || isSameColumn(info, index.deleted())
                || index.auditByProperty().containsValue(info);
    }

    /**
     * 系统自动维护列名（小写）集合：id/deleted 常量 + 审计属性按数据源 NameConversion 折算物理列名（列元数据清单标记路径用）
     *
     * @param nameConversion 数据源命名转换，可为 null（null=按属性原名折算）
     * @return 列名（小写）集合
     */
    static Set<String> managedLowerNames(@Nullable NameConversion nameConversion) {
        var names = new LinkedHashSet<String>();
        names.add(Entity.Fields.id.toLowerCase(Locale.ROOT));
        names.add(Entity.Fields.deleted.toLowerCase(Locale.ROOT));
        for (var property : AUDIT_PROPERTIES) {
            var physicalName = nameConversion == null ? property : nameConversion.convert(property);
            names.add(physicalName.toLowerCase(Locale.ROOT));
        }
        return names;
    }

    /**
     * 剔除写入侧系统维护列（deleted/审计/租户；id 保留——强制包含且新增由系统生成）
     *
     * @param fields 启用字段清单
     * @param index  列索引
     * @return 剔除后的字段清单（保持原序）
     */
    static List<DyApiField> dropWriteFixedFields(List<DyApiField> fields, ColumnIndex index) {
        var fixedLower = new LinkedHashSet<String>();
        if (index.deleted() != null) {
            fixedLower.add(index.deleted().column().name().toLowerCase(Locale.ROOT));
        }
        for (var audit : index.auditByProperty().values()) {
            fixedLower.add(audit.column().name().toLowerCase(Locale.ROOT));
        }
        if (index.tenant() != null) {
            fixedLower.add(index.tenant().column().name().toLowerCase(Locale.ROOT));
        }
        if (fixedLower.isEmpty()) {
            return fields;
        }
        var result = new ArrayList<DyApiField>(fields.size());
        for (var field : fields) {
            var name = field.getName();
            if (name == null || !fixedLower.contains(name.toLowerCase(Locale.ROOT))) {
                result.add(field);
            }
        }
        return result;
    }

    /**
     * 保存校验并按勾选清单筛选响应字段（未传清单=保持全列语义；元数据以实时列元数据刷新，结果按表列序）
     *
     * @param all    全列响应字段（实时列元数据）
     * @param picked 前端勾选清单，可为 null/空（null/空=不筛选）
     * @param idName id 列物理名；表无 id 列为 null
     * @param table  物理表名（异常信息用）
     * @return 启用字段清单
     * @throws ArgumentException 勾选列名称为空、不在表列中或表存在 id 列而清单未含 id 时抛出
     */
    static List<DyApiField> filterCheckedFields(List<DyApiField> all, @Nullable List<DyApiField> picked,
                                                @Nullable String idName, String table) {
        if (ListUtils.isEmpty(picked)) {
            return all;
        }
        var knownLower = new LinkedHashSet<String>();
        for (var field : all) {
            knownLower.add(field.getName().toLowerCase(Locale.ROOT));
        }
        var pickedLower = new LinkedHashSet<String>();
        for (var field : picked) {
            var name = field.getName();
            AssertUtils.notEmpty(name, "响应字段名不能为空");
            AssertUtils.isTrue(knownLower.contains(name.toLowerCase(Locale.ROOT)),
                    "响应字段[" + name + "]不在表[" + table + "]的列中");
            pickedLower.add(name.toLowerCase(Locale.ROOT));
        }
        if (idName != null) {
            AssertUtils.isTrue(pickedLower.contains(idName.toLowerCase(Locale.ROOT)),
                    "表[" + table + "]存在id列，响应字段必须包含id");
        }
        var result = new ArrayList<DyApiField>(pickedLower.size());
        for (var field : all) {
            if (pickedLower.contains(field.getName().toLowerCase(Locale.ROOT))) {
                result.add(field);
            }
        }
        return result;
    }

    /**
     * LIST 过滤条件项
     *
     * @param column 物理列名（数据库原始大小写）
     * @param value  已按列语义类型转换的过滤值
     */
    private record FilterItem(String column, Object value) {
    }

    /**
     * 表列信息（物理元数据 + 语义类型映射结果）
     *
     * @param column 物理列元数据
     * @param kind   语义列类型；方言无法识别导致的映射缺失时为 null
     */
    record ColumnInfo(PhysicalTableColumn column, @Nullable DynamicColumnKind kind) {
    }

    /**
     * 表列索引：列白名单 + 内置列（id/deleted/租户/审计）定位，列名一律忽略大小写
     *
     * @param byLowerName      列名（小写）→ 列信息，保持列序
     * @param auditByProperty  审计属性名 → 列信息（列在表中存在才有条目）
     * @param id               id 列信息；不存在为 null
     * @param deleted          deleted 列信息；不存在为 null
     * @param tenant           租户列信息；未配置或配置的列不存在为 null
     */
    record ColumnIndex(Map<String, ColumnInfo> byLowerName, Map<String, ColumnInfo> auditByProperty,
                       @Nullable ColumnInfo id, @Nullable ColumnInfo deleted, @Nullable ColumnInfo tenant) {
        /**
         * 由列元数据构建列索引（语义类型按数据源方言实时映射，审计列按数据源 NameConversion 折算物理列名后定位）
         *
         * @param client       数据源客户端
         * @param columns      表列元数据（按列序）
         * @param tenantColumn 租户列名，可为空
         * @return 列索引
         */
        static ColumnIndex of(EasyQueryClient client, List<PhysicalTableColumn> columns, @Nullable String tenantColumn) {
            var dialect = resolveDialectOrNull(client);
            var byLowerName = new LinkedHashMap<String, ColumnInfo>();
            for (var column : columns) {
                byLowerName.put(column.name().toLowerCase(Locale.ROOT),
                        new ColumnInfo(column, mapKind(dialect, column)));
            }
            var nameConversion = client.getRuntimeContext().getService(NameConversion.class);
            var auditByProperty = new HashMap<String, ColumnInfo>();
            for (var property : AUDIT_PROPERTIES) {
                var physicalName = nameConversion == null ? property : nameConversion.convert(property);
                var info = byLowerName.get(physicalName.toLowerCase(Locale.ROOT));
                if (info != null) {
                    auditByProperty.put(property, info);
                }
            }
            return new ColumnIndex(byLowerName, auditByProperty,
                    byLowerName.get(Entity.Fields.id.toLowerCase(Locale.ROOT)),
                    byLowerName.get(Entity.Fields.deleted.toLowerCase(Locale.ROOT)),
                    StringUtils.isEmpty(tenantColumn) ? null : byLowerName.get(tenantColumn.toLowerCase(Locale.ROOT)));
        }

        /**
         * 按列名（忽略大小写）查找列信息
         *
         * @param key 列名或请求键，可为空
         * @return 列信息；未命中为 null
         */
        @Nullable
        ColumnInfo find(@Nullable String key) {
            return StringUtils.isEmpty(key) ? null : byLowerName.get(key.toLowerCase(Locale.ROOT));
        }

        /**
         * 按列名（忽略大小写）查找列信息，不存在时报错（列白名单校验）
         *
         * @param key 列名或请求键
         * @return 列信息
         * @throws ArgumentException 列不在表白名单中时抛出
         */
        ColumnInfo require(String key) {
            var info = find(key);
            AssertUtils.notNull(info, "非法字段[" + key + "]");
            return info;
        }
    }
}
