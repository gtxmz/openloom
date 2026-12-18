package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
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
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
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
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：FilterSupport 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataFilterSupport {

    /**
     * in/notIn 的集合条数上限：超过后 SQL 文本与解析开销线性膨胀（Oracle 超过 1000 项直接 ORA-01795，
     * MySQL 可能超过 max_allowed_packet），超出上限直接拒绝并要求调用方拆分
     */
    static final int IN_LIST_MAX = 500;
    /**
     * 模糊匹配输入的最大长度：超长模式串会放大 LIKE 的匹配开销
     */
    static final int LIKE_VALUE_MAX_LENGTH = 200;
    /**
     * 模糊匹配允许的通配符（%、_）数量上限：单个"%"等于全表模糊扫描，必须限制
     */
    static final int LIKE_WILDCARD_MAX = 3;

    @Inject
    private BizDataQueryService queryService;
    @Inject
    private BizDataSchemaSupport schemaSupport;

    /**
         * 外部只读模型的筛选条件（流程伪字段不是外部表物理列，直接拒绝）
         *
         * @param query 查询条件
         * @return 过滤后的筛选条件（无流程伪字段）
         * @throws ArgumentException 含流程伪字段时抛出
         */
    static List<BizDataFilter> externalFilters(BizDataPageQuery query) {

        var result = new ArrayList<BizDataFilter>();
        if (ListUtils.isNotEmpty(query.getFilters())) {
            for (var filter : query.getFilters()) {
                if (FLOW_FIELD_STATE.equals(filter.getField()) || FLOW_FIELD_CURRENT_NODE.equals(filter.getField())) {
                    throw new ArgumentException("外部只读模型不支持按流程字段[" + filter.getField() + "]筛选");
                }
                result.add(filter);
            }
        }
        return result;
    
    }

    /**
         * 构建模型直查的 map 查询：逻辑删除 + 租户隔离 + 流程伪字段反查 + 筛选 + 排序（默认 id 倒序）。
         * <p>分页与流式导出共用同一套条件构建，保证两种取数口径一致。</p>
         *
         * @param model  数据模型
         * @param fields 模型字段行
         * @param query  查询条件（仅取 filters/orders，分页参数不参与）
         * @return 待执行查询
         */
    MapQueryable buildQueryable(SysBizDataModelEntity model, List<SysBizDataModelFieldEntity> fields,
                                        BizDataPageQuery query) {

        var tableName = schemaSupport.getTableName(model);
        boolean cross = schemaSupport.isCrossCompany(model);
        //筛选/排序允许业务字段+内置列（如 create_time）
        var allowColumns = schemaSupport.allowColumns(model, fields);
        //加密列字典：查询算子收口与排序守卫共用（密文序/比较无意义；AES 全禁搜索、Token 部分收口）
        var encryptTypes = FieldEncryptor.encryptTypes(fields);
        //流程伪字段（flowState/flowCurrentNodeNames）先行反查业务数据ID：与业务列条件分步查询，兼容多数据源
        var bizFilters = new ArrayList<BizDataFilter>();
        var flowFilters = new ArrayList<BizDataFilter>();
        if (ListUtils.isNotEmpty(query.getFilters())) {
            for (var filter : query.getFilters()) {
                if (FLOW_FIELD_STATE.equals(filter.getField()) || FLOW_FIELD_CURRENT_NODE.equals(filter.getField())) {
                    flowFilters.add(filter);
                } else {
                    bizFilters.add(filter);
                }
            }
        }
        //final 定赋值以便下方 lambda 引用；空命中换成必不匹配哨兵，保证 in 条件语义正确
        final List<Long> flowDataIds;
        if (flowFilters.isEmpty()) {
            flowDataIds = null;
        } else {
            var matchedIds = queryService.queryFlowDataIds(model.getId(), flowFilters);
            flowDataIds = matchedIds.isEmpty() ? FLOW_NO_MATCH_IDS : matchedIds;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var bindings = BizDataFilterSupport.filterBindings(fields, database);
        var queryable = client.mapQueryable().asTable(tableName).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            appendCompFilter(p, model, cross, builtins);
            if (flowDataIds != null) {
                p.in(Entity.Fields.id, flowDataIds);
            }
            applyFilters(p, bizFilters, allowColumns, encryptTypes, bindings);
        });
        if (ListUtils.isNotEmpty(query.getOrders())) {
            for (var order : query.getOrders()) {
                var col = schemaSupport.checkColumn(order.getField(), allowColumns);
                //加密列密文序无意义：静默忽略会让视图排序配置悄悄失效，直接报错（AES/Token 同禁）
                BizDataFilterSupport.assertSortAllowed(encryptTypes, col);
                queryable = queryable.orderBy(o -> o.getOrderBy(0).column(col), !"desc".equalsIgnoreCase(order.getDir()));
            }
        } else {
            //默认按id倒序，保证分页稳定
            queryable = queryable.orderBy(o -> o.getOrderBy(0).column(Entity.Fields.id), false);
        }
        return queryable;
    
    }

    /**
         * 带逻辑删除+租户过滤的基础查询（过滤按字段行存在性条件化，集合口径见 {@link #builtinColumnsOf}）
         *
         * @param model    数据模型
         * @param builtins 模型实际拥有的内置列集合（由调用方按字段行推导，避免方法内重复查询字段行）
         * @param client   查询客户端（决定执行的数据源）
         * @return 已按存在性追加 deleted=false 与租户/公司隔离条件的 MapQueryable
         */
    MapQueryable scopedQueryable(SysBizDataModelEntity model, Set<String> builtins, EasyQueryClient client) {

        boolean cross = schemaSupport.isCrossCompany(model);
        return client.mapQueryable().asTable(schemaSupport.getTableName(model)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
            appendCompFilter(p, model, cross, builtins);
        });
    
    }

    /**
         * 加密列搜索守卫：AES 方式不支持任何搜索条件（含等值/包含/为空/不为空），仅做加密读写，
         * 行为恒定不随 open-loom.aes.mode（ECB/GCM）变化；Token 与非加密列放行（Token 另有算子收口）
         *
         * @param encryptType 加密方式（null 为非加密，放行）
         * @param fieldKey    字段名（错误定位用）
         * @throws ArgumentException AES 加密列出现搜索条件时抛出
         */
    static void assertSearchAllowed(EncryptType encryptType, String fieldKey) {

        if (encryptType == EncryptType.AES) {
            throw new ArgumentException("AES 加密字段[" + fieldKey + "]不支持搜索条件（该加密方式仅支持加密读写；"
                    + "需要可搜索的加密字段请改用 Token 方式）");
        }
    
    }

    /**
         * 加密列排序守卫：密文序无意义（AES/Token 同禁），未加密列放行
         *
         * @param encryptTypes 加密列字典（fieldKey → 方式）
         * @param fieldKey     排序列名
         * @throws ArgumentException 加密列排序时抛出
         */
    static void assertSortAllowed(Map<String, EncryptType> encryptTypes, String fieldKey) {

        AssertUtils.isFalse(encryptTypes.containsKey(fieldKey), "加密字段[" + fieldKey + "]不支持排序");
    
    }

    /**
         * 筛选条件白名单校验并追加（值全部参数绑定）。
         * <p>加密列算子收口：AES 方式不支持任何搜索条件（含为空/不为空，仅加密读写），全量前置拦截；
         * Token 仅放行 等于/不等于/包含/为空/不为空——等值族值与 in 集合逐项对称加密转换后比较、
         * like 走字符级 token pattern；范围类（gt/ge/lt/le/between）与集合串类（fset/jset）在密文上无意义，直接报错。</p>
         *
         * @param p            where 谓词
         * @param filters      筛选条件列表，可为空
         * @param allowColumns 允许筛选的列白名单
         * @param encryptTypes 加密列字典（fieldKey→方式；算子收口与值加密；可为空）
         * @param bindings     列值绑定表（列名→绑定类型与显示名；缺失列原样透传）
         */
    void applyFilters(WherePredicate<?> p, List<BizDataFilter> filters, Set<String> allowColumns,
                              Map<String, EncryptType> encryptTypes, Map<String, FilterBinding> bindings) {

        if (ListUtils.isEmpty(filters)) {
            return;
        }
        for (var filter : filters) {
            var col = schemaSupport.checkColumn(filter.getField(), allowColumns);
            var op = filter.getOp() == null ? BizDataFilterOp.eq : filter.getOp();
            var encryptType = encryptTypes.get(col);
            //AES 方式不支持任何搜索条件（含 isNull/isNotNull），全量前置拦截
            BizDataFilterSupport.assertSearchAllowed(encryptType, col);
            var encrypted = encryptType == EncryptType.TOKEN;
            //筛选值按列绑定类型转换：字符串日期/数字/布尔不再原样交给驱动；加密列的密文串不做转换
            var bound = encryptType == null ? bindings.get(col) : null;
            var binding = bound == null ? BizFieldValueConverter.BindingKind.PASSTHROUGH : bound.kind();
            var label = bound == null ? col : bound.label();
            //Token 加密列算子收口：密文序与密文子串边界都不可依赖，仅等值族与包含可用
            if (encrypted && (op == BizDataFilterOp.gt || op == BizDataFilterOp.ge || op == BizDataFilterOp.lt
                    || op == BizDataFilterOp.le || op == BizDataFilterOp.between
                    || op == BizDataFilterOp.fset || op == BizDataFilterOp.jset)) {
                throw new ArgumentException("加密字段[" + filter.getField() + "]不支持" + op
                        + "查询：仅支持 等于/不等于/包含/为空/不为空");
            }
            switch (op) {
                case eq ->
                        p.eq(col, BizDataFilterSupport.encryptFilterValue(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label), encrypted));
                case ne ->
                        p.ne(col, BizDataFilterSupport.encryptFilterValue(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label), encrypted));
                case like -> {
                    if (encrypted) {
                        //剥/补 % 后整体加密（token 密文按明文子串对齐）；空词不过滤
                        var pattern = FieldEncryptor.likePattern(
                                filter.getValue() == null ? null : String.valueOf(filter.getValue()));
                        if (StringUtils.isNotEmpty(pattern)) {
                            p.like(col, pattern);
                        }
                    } else {
                        //用户值按字面量匹配：% 与 _ 先转义（否则传一个 "%" 即退化成全列扫描），并限制通配符数量
                        p.like(col, BizDataFilterSupport.escapeLikeValue(filter.getValue(), filter.getField()));
                    }
                }
                case gt -> p.gt(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label));
                case ge -> p.ge(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label));
                case lt -> p.lt(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label));
                case le -> p.le(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label));
                case in -> p.in(col, encrypted
                        ? BizDataFilterSupport.encryptCollectionValues(col, BizDataFilterSupport.requireInList(filter))
                        : BizDataFilterSupport.convertFilterValues(binding, BizDataFilterSupport.requireInList(filter), label));
                case notIn -> p.notIn(col, encrypted
                        ? BizDataFilterSupport.encryptCollectionValues(col, BizDataFilterSupport.requireInList(filter))
                        : BizDataFilterSupport.convertFilterValues(binding, BizDataFilterSupport.requireInList(filter), label));
                case between -> {
                    AssertUtils.notNull(filter.getValue2(), "between算子的第二个值不能为空");
                    p.rangeClosed(col, BizDataFilterSupport.convertFilterValue(binding, filter.getValue(), label),
                            BizDataFilterSupport.convertFilterValue(binding, filter.getValue2(), label));
                }
                case isNull -> p.isNull(col);
                case isNotNull -> p.isNotNull(col);
                //fset：单值/逗号串列的多值命中，OR(col=v OR col LIKE 'v,%' OR col LIKE '%,v' OR col LIKE '%,v,%')，跨方言不依赖 FIND_IN_SET
                case fset -> p.and(() -> p.or(() -> {
                    for (var v : requireStringValues(filter)) {
                        var val = String.valueOf(v);
                        var safe = BizDataFilterSupport.escapeLikeValue(val, filter.getField());
                        p.eq(col, val);
                        p.like(col, safe + ",%");
                        p.like(col, "%," + safe);
                        p.like(col, "%," + safe + ",%");
                    }
                }));
                //jset：JSON 数组列（数组(1000)，前端算子仅对该类型开放）的多值命中，OR(LIKE '%"v"%', LIKE '%[v,%', LIKE '%,v,%', LIKE '%,v]%')，覆盖字符串/数字元素的数组边界
                case jset -> p.and(() -> p.or(() -> {
                    for (var v : requireStringValues(filter)) {
                        var val = String.valueOf(v);
                        var safe = BizDataFilterSupport.escapeLikeValue(val, filter.getField());
                        p.like(col, "%\"" + safe + "\"%");
                        p.like(col, "%[" + safe + ",%");
                        p.like(col, "%," + safe + ",%");
                        p.like(col, "%," + safe + "]%");
                    }
                }));
            }
        }
    
    }

    /**
         * 加密列的标量筛选值转换（值转文本后对称加密；非加密列与 null 原样返回）
         *
         * @param col       列名（错误定位用）
         * @param value     筛选值
         * @param encrypted 是否加密列
         * @return 参与比较的值
         */
    static Object encryptFilterValue(String col, Object value, boolean encrypted) {

        return encrypted && value != null ? FieldEncryptor.encryptValue(col, String.valueOf(value)) : value;
    
    }

    /**
         * 加密列 in/notIn 集合值逐项转换（非加密列原样返回）
         *
         * @param col    列名（错误定位用）
         * @param values 集合值
         * @return 参与比较的值列表
         */
    static List<Object> encryptCollectionValues(String col, Collection<?> values) {

        var result = new ArrayList<>(values.size());
        for (var value : values) {
            result.add(value == null ? null : FieldEncryptor.encryptValue(col, String.valueOf(value)));
        }
        return result;
    
    }

    /**
         * 构建筛选列的值绑定表（模型字段覆盖业务列与内置列；不在字段行内的列缺失即原样透传）
         *
         * @param fields   模型字段列表
         * @param database 目标数据源方言
         * @return 列名→值绑定信息
         */
    static Map<String, FilterBinding> filterBindings(List<SysBizDataModelFieldEntity> fields,
                                                             DynamicDatabase database) {

        var bindings = new LinkedHashMap<String, FilterBinding>(fields.size());
        for (var field : fields) {
            bindings.put(field.getFieldKey(), new FilterBinding(
                    BizFieldValueConverter.bindingOf(field.getType(), database), field.getName()));
        }
        return bindings;
    
    }

    /**
         * 筛选标量值按列绑定类型转换
         *
         * @param binding 列值绑定类型
         * @param value   筛选值
         * @param label   字段显示名
         * @return 转换后的值
         */
    static Object convertFilterValue(BizFieldValueConverter.BindingKind binding, Object value, String label) {

        return BizFieldValueConverter.toColumnValue(binding, value, label);
    
    }

    /**
         * 筛选集合值（in/notIn）逐项按列绑定类型转换
         *
         * @param binding 列值绑定类型
         * @param values  筛选值集合
         * @param label   字段显示名
         * @return 转换后的值列表
         */
    static List<Object> convertFilterValues(BizFieldValueConverter.BindingKind binding, Collection<?> values,
                                                    String label) {

        var result = new ArrayList<>(values.size());
        for (var value : values) {
            result.add(BizFieldValueConverter.toColumnValue(binding, value, label));
        }
        return result;
    
    }

    /**
         * 校验筛选值为非空集合并转为去空字符串列表（fset/jset 算子专用）
         *
         * @param filter 筛选条件
         * @return 非空字符串值列表
         */
    List<String> requireStringValues(BizDataFilter filter) {

        AssertUtils.isTrue(filter.getValue() instanceof Collection<?> collection && !collection.isEmpty(),
                "筛选字段[" + filter.getField() + "]的" + filter.getOp() + "算子值必须为非空集合");
        return collection(filter.getValue()).stream().filter(Objects::nonNull).map(String::valueOf).filter(v -> !v.isEmpty()).toList();
    
    }

    /**
         * 断言值为集合并返回
         *
         * @param value 筛选值
         * @return 集合形态的值
         */
    Collection<?> collection(Object value) {

        return (Collection<?>) value;
    
    }

    /**
         * 校验筛选值为非空集合（in/notIn 算子专用）
         *
         * @param filter 筛选条件
         * @return 非空集合值
         */
    static Collection<?> requireCollection(BizDataFilter filter) {

        AssertUtils.isTrue(filter.getValue() instanceof Collection<?> collection && !collection.isEmpty(),
                "筛选字段[" + filter.getField() + "]的" + filter.getOp() + "算子值必须为非空集合");
        return (Collection<?>) filter.getValue();
    
    }

    /**
     * 校验 in/notIn 的集合规模：超过 {@link #IN_LIST_MAX} 直接拒绝。
     * <p>超长 IN 列表会让 SQL 文本与解析栈线性膨胀（Oracle 超过 1000 项报 ORA-01795，
     * MySQL/SQL Server 可能突破报文上限），平台不做自动切分，要求调用方拆成多条条件或改用范围条件。</p>
     *
     * @param filter 筛选条件
     * @return 非空集合值（条数已在上限内）
     * @throws ArgumentException 集合为空或超过上限时抛出
     */
    static Collection<?> requireInList(BizDataFilter filter) {

        var values = requireCollection(filter);
        AssertUtils.isTrue(values.size() <= IN_LIST_MAX,
                "筛选字段[" + filter.getField() + "]的" + filter.getOp() + "算子最多支持" + IN_LIST_MAX
                        + "项，当前" + values.size() + "项，请拆分条件");
        return values;
    
    }

    /**
     * 模糊匹配值安全化：长度与通配符数量设上限，并把 %、_ 与转义符 \ 转义为字面量，
     * 避免调用方传入纯通配符（如 "%"）把条件退化成全列扫描
     *
     * @param value 原始模糊匹配值（脚本/前端传入）
     * @param field 字段键（异常定位用）
     * @return 已转义的匹配值；入参为 null 时返回 null
     * @throws ArgumentException 通配符数量超限时抛出
     */
    static String escapeLikeValue(Object value, String field) {

        if (value == null) {
            return null;
        }
        var text = String.valueOf(value);
        if (text.length() > LIKE_VALUE_MAX_LENGTH) {
            text = text.substring(0, LIKE_VALUE_MAX_LENGTH);
        }
        long wildcards = text.chars().filter(ch -> ch == '%' || ch == '_').count();
        AssertUtils.isTrue(wildcards <= LIKE_WILDCARD_MAX,
                "筛选字段[" + field + "]的模糊匹配通配符不能超过" + LIKE_WILDCARD_MAX + "个");
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    
    }

    /**
         * 追加租户/公司隔离过滤：隔离业务且模型有 comp_id 字段行时按当前公司过滤；
         * 模型声明 sharedRowVisible 时改走平台共享行口径——comp_id 为空的行视为共享行，对所有租户可见
         *
         * @param p        where 谓词
         * @param model    被查询的数据模型（共享行开关取其自身声明）
         * @param cross    业务是否租户/公司隔离
         * @param builtins 模型实际拥有的内置列集合
         */
    void appendCompFilter(WherePredicate<?> p, SysBizDataModelEntity model, boolean cross, Set<String> builtins) {

        if (!cross || !builtins.contains(COMPANY_COLUMN)) {
            return;
        }
        if (Boolean.TRUE.equals(model.getSharedRowVisible())) {
            p.and(() -> p.or(() -> {
                p.eq(COMPANY_COLUMN, AuthSupport.getCompIdNotNull());
                p.isNull(COMPANY_COLUMN);
            }));
        } else {
            p.eq(COMPANY_COLUMN, AuthSupport.getCompIdNotNull());
        }
    
    }
}
