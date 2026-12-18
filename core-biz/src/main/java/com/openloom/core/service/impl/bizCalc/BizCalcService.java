package com.openloom.core.service.impl.bizCalc;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.*;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.bizCalc.*;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataFilterOp;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizQuery.BizCalcMonitorItemDTO;
import com.openloom.core.domain.bizQuery.BizQueryMonitorQuery;
import com.openloom.core.domain.bizQuery.BizQueryScriptDTO;
import com.openloom.core.domain.bizQuery.SysBizCalcTraceEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizCalcTraceEntityProxy;
import com.openloom.core.query.QueryScriptExecutor;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.api.IApiConfigService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizQuery.IBizQueryScriptService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ConditionExprValidator;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.*;

/**
 * 业务数据字段计算服务实现。
 *
 * <p>执行模型：读配置 → 依赖拓扑排序 → 逐字段求值 → 按字段策略落库/降级 → 写留痕。
 * 四种执行器共用同一条归一化与失败策略，保证同配置在试算、提交、回存、重算、读时口径一致。</p>
 *
 * <p>安全边界：公式表达式复用工作流条件分支的 SnEL 安全校验（禁方法调用/@bean）；
 * 关联/脚本取数走只读通道（readRows / 查询脚本只读门面），不可能写库。</p>
 */
@Component
@Valid
@XSlf4j
public class BizCalcService extends BaseService<SysBizCalcTraceEntity, SysBizCalcTraceEntityProxy>
        implements IBizCalcService {
    /**
     * 支持的计算方式
     */
    private static final Set<String> CALC_TYPES = Set.of(CALC_FORMULA, CALC_LOOKUP, CALC_EXTERNAL, CALC_SCRIPT);
    /**
     * 支持的计算存储
     */
    private static final Set<String> CALC_STORAGES = Set.of(CALC_STORAGE_MATERIALIZED, CALC_STORAGE_READ_TIME);
    /**
     * 支持计算的字段类型（数组/对象/ID 不参与计算，避免结构化值被标量覆盖）
     */
    private static final Set<String> CALC_SUPPORTED_TYPES = Set.of(
            BizDesignFieldConstants.FIELD_TYPE_TEXT, "LONG_TEXT", BizDesignFieldConstants.FIELD_TYPE_CODE,
            "INTEGER", BizDesignFieldConstants.FIELD_TYPE_DECIMAL, "DATE", "TIME", "DATETIME", "BOOLEAN");
    /**
     * 失败策略：阻断 / 保留旧值
     */
    private static final Set<String> FAIL_POLICIES = Set.of("BLOCK", "KEEP");
    /**
     * 模型取数来源：数据库视图（只读，不支持计算字段）
     */
    private static final String SOURCE_DB_VIEW = "dbView";
    /**
     * 模型存储类型：外部只读数据源（只读，不支持计算字段）
     */
    private static final String STORAGE_EXTERNAL = "EXTERNAL";
    /**
     * 试算令牌有效期（秒）
     */
    private static final int TRIAL_SECONDS = 600;
    /**
     * 计算监控默认统计窗口（小时）
     */
    private static final int MONITOR_WINDOW_HOURS = 24;
    /**
     * 计算监控最大统计跨度（天）
     */
    private static final int MONITOR_MAX_SPAN_DAYS = 31;
    /**
     * 计算监控单次扫描留痕上限（防止大表全量拉取）
     */
    private static final int MONITOR_MAX_ROWS = 20000;
    /**
     * 公式变量识别：简单标识符（字段键口径）
     */
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /**
     * 公式保留字（非字段变量）
     */
    private static final Set<String> RESERVED_WORDS = Set.of(
            "true", "false", "null", "and", "or", "not", "eq", "ne", "gt", "ge", "lt", "le", "in", "like");
    /**
     * 公式内置变量（不参与依赖识别）
     */
    private static final Set<String> BUILTIN_VARS = Set.of("user", "userName", "now", "data");
    /**
     * 时间格式
     */
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    @Inject
    private BizModelMetaService metaService;
    @Inject
    private IBizDataService dataService;
    @Inject
    private IBizQueryScriptService queryScriptService;
    @Inject
    private QueryScriptExecutor queryScriptExecutor;
    @Inject
    private IApiConfigService apiConfigService;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private IDynamicPageService dynamicPageService;

    @Override
    public List<BizCalcFieldDef> calcFields(Long modelId) {
        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var defs = new ArrayList<BizCalcFieldDef>();
        for (var field : meta.getFields()) {
            if (!isCalcField(field)) {
                continue;
            }
            defs.add(BizCalcFieldDef.of(field, parseConfig(field, field.getFieldKey())));
        }
        if (defs.isEmpty()) {
            return defs;
        }
        return sortByDependency(defs);
    }

    @Override
    public void validateFieldConfig(Long modelId, SysBizDataModelFieldEntity field) {
        if (!isCalcField(field)) {
            return;
        }
        var label = "计算字段[" + field.getName() + "]";
        var calcType = field.getCalcType().toUpperCase();
        AssertUtils.isTrue(CALC_TYPES.contains(calcType),
                label + "的计算方式仅支持 FORMULA/LOOKUP/EXTERNAL/SCRIPT");
        var storage = StringUtils.isEmpty(field.getCalcStorage()) ? CALC_STORAGE_MATERIALIZED : field.getCalcStorage().toUpperCase();
        AssertUtils.isTrue(CALC_STORAGES.contains(storage),
                label + "的计算存储仅支持 MATERIALIZED/READ_TIME");
        AssertUtils.isTrue(CALC_SUPPORTED_TYPES.contains(field.getType()),
                label + "的字段类型[" + field.getType() + "]不支持计算（仅支持文本/长文本/编码/整数/小数/日期/时间/日期时间/布尔）");
        AssertUtils.isTrue(StringUtils.isEmpty(field.getEncryptType()) || "NONE".equalsIgnoreCase(field.getEncryptType()),
                label + "不支持加密存储（计算值参与比较与展示，加密会破坏计算与检索口径）");
        var config = parseConfig(field, field.getFieldKey());
        var onFail = StringUtils.isEmpty(config.getOnFail()) ? "BLOCK" : config.getOnFail().toUpperCase();
        AssertUtils.isTrue(FAIL_POLICIES.contains(onFail), label + "的失败策略仅支持 BLOCK/KEEP");
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        AssertUtils.isTrue(!Boolean.TRUE.equals(field.getBuiltIn()),
                label + "是系统内置字段，不支持配置计算");
        var model = meta.getModel();
        var readOnlySource = SOURCE_DB_VIEW.equalsIgnoreCase(model.getSourceType())
                || STORAGE_EXTERNAL.equalsIgnoreCase(model.getStorageType());
        AssertUtils.isTrue(!readOnlySource,
                label + "所在模型的取数来源为只读（数据库视图/外部数据源），不支持配置计算");
        var fieldKeys = new HashSet<String>();
        for (var item : meta.getFields()) {
            fieldKeys.add(item.getFieldKey());
        }
        switch (calcType) {
            case CALC_FORMULA -> {
                AssertUtils.isTrue(StringUtils.isNotEmpty(config.getExpression()), label + "必须填写公式表达式");
                ConditionExprValidator.assertValid(config.getExpression(), label);
                for (var var : formulaVariables(config.getExpression())) {
                    AssertUtils.isTrue(fieldKeys.contains(var),
                            label + "的公式引用了不存在的字段[" + var + "]（变量须为字段键）");
                }
            }
            case CALC_LOOKUP -> {
                AssertUtils.notNull(config.getRefModelId(), label + "必须选择引用数据模型");
                AssertUtils.isTrue(StringUtils.isNotEmpty(config.getMatchField()), label + "必须选择本模型匹配字段");
                AssertUtils.isTrue(StringUtils.isNotEmpty(config.getRefMatchField()), label + "必须选择引用模型匹配字段");
                AssertUtils.isTrue(StringUtils.isNotEmpty(config.getValueField()), label + "必须选择引用模型的取值字段");
                AssertUtils.isTrue(fieldKeys.contains(config.getMatchField()),
                        label + "的匹配字段[" + config.getMatchField() + "]不存在");
                var refMeta = metaService.getMeta(config.getRefModelId());
                AssertUtils.notNull(refMeta, label + "的引用数据模型[" + config.getRefModelId() + "]不存在");
                var refKeys = new HashSet<String>();
                for (var item : refMeta.getFields()) {
                    refKeys.add(item.getFieldKey());
                }
                AssertUtils.isTrue(refKeys.contains(config.getRefMatchField()),
                        label + "的引用匹配字段[" + config.getRefMatchField() + "]在引用模型中不存在");
                AssertUtils.isTrue(refKeys.contains(config.getValueField()),
                        label + "的取值字段[" + config.getValueField() + "]在引用模型中不存在");
            }
            case CALC_EXTERNAL -> {
                AssertUtils.notNull(config.getApiId(), label + "必须选择外部接口");
                AssertUtils.notNull(apiConfigService.getById(config.getApiId()),
                        label + "的外部接口[" + config.getApiId() + "]不存在");
                if (config.getRequestFields() != null) {
                    for (var entry : config.getRequestFields().entrySet()) {
                        AssertUtils.isTrue(fieldKeys.contains(entry.getValue()),
                                label + "的外部请求映射引用了不存在的字段[" + entry.getValue() + "]");
                    }
                }
            }
            case CALC_SCRIPT -> {
                AssertUtils.notNull(config.getScriptId(), label + "必须选择取值脚本");
                var script = queryScriptService.getPublished(config.getScriptId());
                AssertUtils.notNull(script, label + "的脚本[" + config.getScriptId() + "]未发布");
                AssertUtils.isTrue(SCRIPT_CALC.equalsIgnoreCase(script.getScene()),
                        label + "只能绑定类型为「字段计算」的脚本");
            }
            default -> throw new ArgumentException(label + "的计算方式不合法");
        }
        //依赖环检测：把当前字段替换进模型现有定义后整体排序，命中环直接拒绝保存
        var defs = new ArrayList<BizCalcFieldDef>();
        for (var item : meta.getFields()) {
            if (!isCalcField(item)) {
                continue;
            }
            if (item.getFieldKey().equals(field.getFieldKey())) {
                defs.add(BizCalcFieldDef.of(field, config));
            } else {
                defs.add(BizCalcFieldDef.of(item, parseConfig(item, item.getFieldKey())));
            }
        }
        sortByDependency(defs);
    }

    @Override
    public Map<String, Object> applyOnWrite(Long modelId, Long recordId, String stage, Map<String, Object> data,
                                            String trialToken, String confirmToken) {
        AssertUtils.notNull(data, "数据内容不能为空");
        var defs = calcFields(modelId).stream().filter(def -> !def.readTime()).toList();
        if (defs.isEmpty()) {
            return Map.of();
        }
        var traceId = UUID.randomUUID().toString().replace("-", "");
        var computed = new LinkedHashMap<String, Object>();
        var digest = HashUtils.sha256(JsonUtils.serialize(data));
        for (var def : defs) {
            var item = evaluateAndApply(def, modelId, recordId, stage, data, traceId, digest);
            if (CALC_STATUS_SUCCESS.equals(item.getStatus())) {
                computed.put(def.fieldKey(), item.getValue());
            }
        }
        if (StringUtils.isNotEmpty(trialToken)) {
            assertNoDiff(trialToken, confirmToken, computed);
            cacheService.remove(CacheKey.CALC_TRIAL + trialToken);
        }
        return computed;
    }

    @Override
    public void applyReadTime(Long modelId, List<Map<String, Object>> rows) {
        if (ListUtils.isEmpty(rows)) return;
        var defs = calcFields(modelId).stream().filter(BizCalcFieldDef::readTime).toList();
        if (defs.isEmpty()) return;
        var traceId = UUID.randomUUID().toString().replace("-", "");
        try (var ignored = BizCalcLookupPrefetch.open(defs, rows, dataService)) {
            for (var row : rows) {
                if (row == null) {
                    continue;
                }
                for (var def : defs) {
                    var item = evaluateAndApply(def, modelId, idOf(row.get("id")), null, row, traceId, null);
                    if (CALC_STATUS_FAILED.equals(item.getStatus())) {
                        appendWarning(row, def, item.getMessage());
                    }
                }
            }
        }
    }

    @Override
    public BizCalcRunResult preview(BizCalcPreviewQuery query) {
        AssertUtils.notNull(query, "试算参数不能为空");
        AssertUtils.notNull(query.getModelId(), "数据模型ID不能为空");
        checkCalcAccess(query.getModelId(), query.getRecordId(), false);
        var defs = targetDefs(query.getModelId(), query.getFields(), true);
        var data = new LinkedHashMap<String, Object>();
        if (query.getData() != null) {
            data.putAll(query.getData());
        }
        var start = System.nanoTime();
        var traceId = UUID.randomUUID().toString().replace("-", "");
        var digest = HashUtils.sha256(JsonUtils.serialize(data));
        var items = new ArrayList<BizCalcValue>();
        var snapshot = new BizCalcTrialSnapshot();
        snapshot.setModelId(query.getModelId());
        snapshot.setRecordId(query.getRecordId());
        for (var def : defs) {
            var item = evaluateAndApply(def, query.getModelId(), query.getRecordId(), STAGE_TRIAL, data, traceId, digest);
            items.add(item);
            if (CALC_STATUS_SUCCESS.equals(item.getStatus())) {
                snapshot.getValues().put(def.fieldKey(), item.getValue());
            }
        }
        var token = UUID.randomUUID().toString().replace("-", "");
        cacheService.store(CacheKey.CALC_TRIAL + token, snapshot, TRIAL_SECONDS);
        var result = new BizCalcRunResult();
        result.setItems(items);
        result.setTrialToken(token);
        result.setCostMs((int) ((System.nanoTime() - start) / 1_000_000));
        return result;
    }

    @Override
    public BizCalcRunResult recalc(BizCalcRecalcQuery query) {
        AssertUtils.notNull(query, "重算参数不能为空");
        AssertUtils.notNull(query.getModelId(), "数据模型ID不能为空");
        AssertUtils.notNull(query.getRecordId(), "重算必须指定业务数据行");
        checkCalcAccess(query.getModelId(), query.getRecordId(), true);
        var row = readRow(query.getModelId(), query.getRecordId());
        AssertUtils.notNull(row, "业务数据行[" + query.getRecordId() + "]不存在");
        var data = new LinkedHashMap<>(row);
        var defs = calcFields(query.getModelId()).stream()
                .filter(def -> !def.readTime())
                .filter(def -> Boolean.TRUE.equals(def.config().getRecalcable()))
                .toList();
        AssertUtils.isFalse(defs.isEmpty(), "该模型没有允许重算的计算字段");
        var targets = new LinkedHashSet<String>();
        if (ListUtils.isNotEmpty(query.getFields())) {
            targets.addAll(query.getFields());
        } else {
            defs.forEach(def -> targets.add(def.fieldKey()));
        }
        var start = System.nanoTime();
        var traceId = UUID.randomUUID().toString().replace("-", "");
        var digest = HashUtils.sha256(JsonUtils.serialize(data));
        var items = new ArrayList<BizCalcValue>();
        var values = new LinkedHashMap<String, Object>();
        for (var def : defs) {
            var traceStage = targets.contains(def.fieldKey()) ? STAGE_RECALC : null;
            var item = evaluateAndApply(def, query.getModelId(), query.getRecordId(), traceStage, data, traceId, digest);
            if (targets.contains(def.fieldKey())) {
                items.add(item);
                if (CALC_STATUS_SUCCESS.equals(item.getStatus())) {
                    values.put(def.fieldKey(), item.getValue());
                }
            }
        }
        if (!values.isEmpty()) {
            dataService.updateCalcValues(query.getModelId(), query.getRecordId(), values);
        }
        var result = new BizCalcRunResult();
        result.setItems(items);
        result.setCostMs((int) ((System.nanoTime() - start) / 1_000_000));
        return result;
    }

    /**
     * 按目标字段过滤计算定义（试算默认只取开启试算的字段）
     *
     * @param modelId 数据模型ID
     * @param fields  目标字段键（空=按默认口径）
     * @param trial   是否试算口径（true 时只取 trialEnabled 的字段）
     * @return 目标计算定义（保持依赖顺序）
     */
    private List<BizCalcFieldDef> targetDefs(Long modelId, List<String> fields, boolean trial) {
        var all = calcFields(modelId);
        var explicit = ListUtils.isNotEmpty(fields);
        var wanted = new HashSet<String>();
        if (explicit) {
            wanted.addAll(fields);
        }
        return all.stream()
                .filter(def -> explicit ? wanted.contains(def.fieldKey())
                        : !trial || Boolean.TRUE.equals(def.config().getTrialEnabled()))
                .toList();
    }

    /**
     * 单字段求值并按失败策略写入数据行（成功覆盖、失败按 BLOCK 抛异常或 KEEP 保留原值）
     *
     * @param def      计算定义
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param stage    留痕阶段（空=不留痕，如读时计算/非目标字段）
     * @param data     数据行（就地写入）
     * @param traceId  链路标识
     * @param digest   输入摘要（空=不参与幂等）
     * @return 求值结果
     */
    private BizCalcValue evaluateAndApply(BizCalcFieldDef def, Long modelId, Long recordId, String stage,
                                          Map<String, Object> data, String traceId, String digest) {
        var start = System.nanoTime();
        BizCalcValue item;
        try {
            var cached = lookupCached(def, modelId, recordId, digest);
            if (cached != null) {
                item = BizCalcValue.success(def, cached, "CACHED", (System.nanoTime() - start) / 1_000_000);
            } else {
                var raw = execute(def, modelId, recordId, data);
                var value = normalizeValue(def, raw);
                item = BizCalcValue.success(def, value, sourceOf(def), (System.nanoTime() - start) / 1_000_000);
            }
            data.put(def.fieldKey(), item.getValue());
        } catch (RuntimeException e) {
            var message = rootMessage(e);
            item = BizCalcValue.failed(def, message, (System.nanoTime() - start) / 1_000_000);
            item.setSource(sourceOf(def));
            //审计：计算失败（含读时计算，stage 为空），便于按字段收敛问题
            log.warn("[CALC-FAILED] modelId={}, recordId={}, field={}, stage={}, message={}",
                    modelId, recordId, def.fieldKey(), stage, message);
            if (blockOnFail(def)) {
                writeTrace(def, modelId, recordId, stage, item, digest, traceId);
                throw new BusinessException("计算字段[" + def.name() + "]计算失败：" + message);
            }
            if (!data.containsKey(def.fieldKey()) && recordId != null) {
                var old = readRow(modelId, recordId);
                if (old != null) {
                    data.put(def.fieldKey(), old.get(def.fieldKey()));
                }
            }
        }
        writeTrace(def, modelId, recordId, stage, item, digest, traceId);
        return item;
    }

    /**
     * 执行计算（不归一化、不落库）；失败以运行时异常上抛
     *
     * @param def      计算定义
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param data     数据行
     * @return 原始计算结果
     */
    private Object execute(BizCalcFieldDef def, Long modelId, Long recordId, Map<String, Object> data) {
        return switch (def.calcType().toUpperCase()) {
            case CALC_FORMULA -> executeFormula(def, data);
            case CALC_LOOKUP -> executeLookup(def, data);
            case CALC_EXTERNAL -> executeExternal(def, data);
            case CALC_SCRIPT -> executeScript(def, modelId, recordId, data);
            default -> throw new ArgumentException("计算字段[" + def.name() + "]的计算方式[" + def.calcType() + "]不支持");
        };
    }

    /**
     * 公式计算（SnEL，变量=字段键 + user/userName/now/data）
     *
     * @param def  计算定义
     * @param data 数据行
     * @return 计算结果
     */
    private Object executeFormula(BizCalcFieldDef def, Map<String, Object> data) {
        var expression = def.config().getExpression();
        if (StringUtils.isEmpty(expression)) {
            throw new ArgumentException("计算字段[" + def.name() + "]未配置公式表达式");
        }
        var compiled = BizCalcFormulaCache.compile(expression, "计算字段[" + def.name() + "]");
        var ctx = new HashMap<>(data);
        var userInfo = AuthSupport.getUserInfo();
        ctx.put("user", AuthSupport.getLoginId());
        ctx.put("userName", userInfo == null ? null : userInfo.getName());
        ctx.put("now", LocalDateTime.now());
        ctx.put("data", data);
        try {
            return compiled.eval(ctx);
        } catch (Exception e) {
            throw new ArgumentException("公式执行异常: " + rootMessage(e));
        }
    }

    /**
     * 关联取值：按本行匹配字段值读取引用模型首行取值字段
     *
     * @param def  计算定义
     * @param data 数据行
     * @return 引用值（未命中为 null）
     */
    private Object executeLookup(BizCalcFieldDef def, Map<String, Object> data) {
        var config = def.config();
        var local = data.get(config.getMatchField());
        if (isEmptyValue(local)) return null;
        //页级预取命中时直接取值（一次 in 查询覆盖整页），未预取回退逐行查询
        var prefetched = BizCalcLookupPrefetch.lookup(config.getRefModelId(), config.getRefMatchField(), local);
        if (prefetched != null) return prefetched.value(config.getValueField(), config.getRefMatchField(), local);
        var filter = new BizDataFilter();
        filter.setField(config.getRefMatchField());
        filter.setOp(BizDataFilterOp.eq);
        filter.setValue(local);
        var rows = dataService.readRows(config.getRefModelId(), List.of(filter), null, 0, 2);
        if (ListUtils.isEmpty(rows)) return null;
        if (rows.size() > 1) {
            throw new ArgumentException("关联取值命中多行（匹配字段[" + config.getRefMatchField() + "]=[" + local + "]），请改用唯一字段匹配");
        }
        return rows.getFirst().get(config.getValueField());
    }

    /**
     * 外部取值：按配置调用接口配置（sys_api_config），按路径读取响应值
     *
     * @param def  计算定义
     * @param data 数据行
     * @return 接口响应中的目标值
     */
    private Object executeExternal(BizCalcFieldDef def, Map<String, Object> data) {
        var config = def.config();
        var request = new LinkedHashMap<String, Object>();
        if (config.getRequestFields() == null || config.getRequestFields().isEmpty()) {
            request.putAll(data);
        } else {
            for (var entry : config.getRequestFields().entrySet()) {
                request.put(entry.getKey(), data.get(entry.getValue()));
            }
        }
        var body = HttpSupport.of(config.getApiId()).jsonBody(request).execute();
        if (StringUtils.isEmpty(body)) {
            throw new ArgumentException("外部接口返回空响应");
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(body);
        } catch (Exception e) {
            throw new ArgumentException("外部接口响应不是合法 JSON");
        }
        if (StringUtils.isEmpty(config.getOutputPath())) {
            return parsed;
        }
        Object current = parsed;
        for (var segment : config.getOutputPath().split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
        }
        return current;
    }

    /**
     * 脚本取值：执行已发布的 CALC 类型查询脚本（只读门面），按输出键取结果
     *
     * @param def      计算定义
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param data     数据行
     * @return 脚本返回值中的目标值
     */
    private Object executeScript(BizCalcFieldDef def, Long modelId, Long recordId, Map<String, Object> data) {
        var config = def.config();
        BizQueryScriptDTO script = queryScriptService.getPublished(config.getScriptId());
        var input = new LinkedHashMap<>(data);
        input.put("recordId", recordId);
        var ret = queryScriptExecutor.executeCalc(script, modelId, input);
        if (StringUtils.isNotEmpty(config.getOutputField())) {
            return ret.get(config.getOutputField());
        }
        if (ret.containsKey(def.fieldKey())) {
            return ret.get(def.fieldKey());
        }
        if (ret.size() == 1) {
            return ret.values().iterator().next();
        }
        throw new ArgumentException("脚本返回多个键，请指定输出键");
    }

    /**
     * 结果归一化：按字段类型转换并处理空值策略与小数位
     *
     * @param def 计算定义
     * @param raw 原始值
     * @return 归一化值
     */
    private Object normalizeValue(BizCalcFieldDef def, Object raw) {
        if (isEmptyValue(raw)) {
            if ("ZERO".equalsIgnoreCase(def.config().getEmptyPolicy())) {
                return zeroOf(def.type());
            }
            return null;
        }
        var type = def.type() == null ? "" : def.type().toUpperCase();
        return switch (type) {
            case BizDesignFieldConstants.FIELD_TYPE_DECIMAL -> toDecimal(def, raw);
            case "INTEGER" -> toDecimal(def, raw).setScale(0, roundingOf(def)).longValue();
            case "BOOLEAN" -> toBoolean(raw);
            case "DATE" -> formatDateOrDateTime(raw, DATE_FMT);
            case "DATETIME" -> formatDateOrDateTime(raw, DATETIME_FMT);
            case "TIME" -> formatDateOrDateTime(raw, TIME_FMT);
            default -> raw instanceof String s ? s : JsonUtils.serialize(raw);
        };
    }

    /**
     * 转 decimal 并按配置精度/舍入归一到字段小数位
     *
     * @param def 计算定义
     * @param raw 原始值
     * @return 归一化后的 decimal
     */
    private BigDecimal toDecimal(BizCalcFieldDef def, Object raw) {
        BigDecimal value;
        if (raw instanceof BigDecimal decimal) {
            value = decimal;
        } else if (raw instanceof Number number) {
            value = new BigDecimal(number.toString());
        } else {
            try {
                value = new BigDecimal(String.valueOf(raw).trim());
            } catch (NumberFormatException e) {
                throw new ArgumentException("计算结果[" + raw + "]不是合法数值");
            }
        }
        var scale = def.config().getPrecision() != null ? def.config().getPrecision()
                : (def.scale() != null ? def.scale() : 2);
        return value.setScale(Math.max(scale, 0), roundingOf(def));
    }

    /**
     * 舍入方式（配置缺失或非法时按 HALF_UP）
     *
     * @param def 计算定义
     * @return 舍入模式
     */
    private RoundingMode roundingOf(BizCalcFieldDef def) {
        var name = def.config().getRounding();
        if (StringUtils.isEmpty(name)) {
            return RoundingMode.HALF_UP;
        }
        try {
            return RoundingMode.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException e) {
            return RoundingMode.HALF_UP;
        }
    }

    /**
     * 布尔归一化
     *
     * @param raw 原始值
     * @return 布尔值
     */
    private Boolean toBoolean(Object raw) {
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof Number n) {
            return n.intValue() != 0;
        }
        var text = String.valueOf(raw).trim().toLowerCase();
        return "true".equals(text) || "1".equals(text) || "是".equals(text) || "y".equals(text) || "yes".equals(text);
    }

    /**
     * 日期/时间归一化为字符串（保持与动态表落库格式一致）
     *
     * @param raw    原始值
     * @param format 目标格式
     * @return 格式化文本
     */
    private String formatDateOrDateTime(Object raw, DateTimeFormatter format) {
        if (raw instanceof LocalDateTime dt) {
            return dt.format(format);
        }
        if (raw instanceof LocalDate date) {
            return date.format(format);
        }
        if (raw instanceof LocalTime time) {
            return time.format(format);
        }
        return String.valueOf(raw);
    }

    /**
     * 空值零值（按字段类型）
     *
     * @param type 字段类型
     * @return 零值
     */
    private Object zeroOf(String type) {
        if (BizDesignFieldConstants.FIELD_TYPE_DECIMAL.equals(type)) {
            return BigDecimal.ZERO;
        }
        if ("INTEGER".equals(type)) {
            return 0L;
        }
        if ("BOOLEAN".equals(type)) {
            return false;
        }
        return "";
    }

    /**
     * 是否空值（null/空串/空白串）
     *
     * @param value 值
     * @return true=空
     */
    private boolean isEmptyValue(Object value) {
        return value == null || (value instanceof CharSequence cs && cs.toString().isBlank());
    }

    /**
     * 失败是否阻断（BLOCK 默认）
     *
     * @param def 计算定义
     * @return true=阻断
     */
    private boolean blockOnFail(BizCalcFieldDef def) {
        var policy = def.config().getOnFail();
        return StringUtils.isEmpty(policy) || "BLOCK".equalsIgnoreCase(policy);
    }

    /**
     * 幂等命中：写路径（有 recordId 与摘要）且为外部/脚本取值时，复用同摘要的成功留痕值
     *
     * @param def      计算定义
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param digest   输入摘要
     * @return 命中的历史值；未命中为 null
     */
    private Object lookupCached(BizCalcFieldDef def, Long modelId, Long recordId, String digest) {
        if (recordId == null || StringUtils.isEmpty(digest)) {
            return null;
        }
        var type = def.calcType().toUpperCase();
        if (!CALC_EXTERNAL.equals(type) && !CALC_SCRIPT.equals(type)) {
            return null;
        }
        var ver = def.config().getCalcVer() == null ? 0 : def.config().getCalcVer();
        var trace = db.queryable(SysBizCalcTraceEntity.class)
                .where(t -> {
                    t.modelId().eq(modelId);
                    t.recordId().eq(recordId);
                    t.fieldKey().eq(def.fieldKey());
                    t.status().eq(CALC_STATUS_SUCCESS);
                    t.inputDigest().eq(digest);
                    t.calcVer().eq(ver);
                })
                .orderBy(t -> t.id().desc())
                .firstOrNull();
        if (trace == null || StringUtils.isEmpty(trace.getValue())) {
            return null;
        }
        try {
            return JsonUtils.deserialize(trace.getValue());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 写留痕（阶段为空时跳过，如读时计算与非目标字段）
     *
     * @param def      计算定义
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @param stage    触发阶段
     * @param item     求值结果
     * @param digest   输入摘要
     * @param traceId  链路标识
     */
    private void writeTrace(BizCalcFieldDef def, Long modelId, Long recordId, String stage,
                            BizCalcValue item, String digest, String traceId) {
        if (StringUtils.isEmpty(stage)) {
            return;
        }
        try {
            var entity = new SysBizCalcTraceEntity();
            entity.setId(IdUtils.getId());
            entity.setModelId(modelId);
            entity.setRecordId(recordId);
            entity.setFieldKey(def.fieldKey());
            entity.setStage(stage);
            entity.setStatus(item.getStatus());
            if (item.getValue() != null) {
                entity.setValue(JsonUtils.serialize(item.getValue()));
            }
            entity.setSourceRef(item.getSource());
            entity.setInputDigest(digest != null && digest.length() > 64 ? digest.substring(0, 64) : digest);
            entity.setCalcVer((def.config().getCalcVer() == null ? 0 : def.config().getCalcVer()));
            entity.setCostMs(item.getCostMs());
            entity.setOperatorId(AuthSupport.getLoginId());
            entity.setTraceId(traceId);
            db.insertable(entity).executeRows();
        } catch (RuntimeException e) {
            //留痕是旁路：写失败只告警，不影响计算结果与业务落库
            log.warn("字段计算留痕写入失败: modelId={}, field={}, stage={}", modelId, def.fieldKey(), stage, e);
        }
    }

    /**
     * 差异确认：试算值与本次重算值不一致且未确认时抛 611，确认后按最终值落库
     *
     * @param trialToken   试算令牌
     * @param confirmToken 确认令牌（非空=已确认，直接放行）
     * @param computed     本次重算结果
     */
    private void assertNoDiff(String trialToken, String confirmToken, Map<String, Object> computed) {
        BizCalcTrialSnapshot snapshot = cacheService.get(CacheKey.CALC_TRIAL + trialToken,
                new TypeReference<BizCalcTrialSnapshot>() {
                }.getType());
        if (StringUtils.isNotEmpty(confirmToken)) {
            //审计：用户已确认按本次重算值提交（差异确认事件，仅记录不放行二次拦截）
            log.warn("[CALC-DIFF-CONFIRMED] modelId={}, recordId={}, token={}",
                    snapshot == null ? null : snapshot.getModelId(),
                    snapshot == null ? null : snapshot.getRecordId(), confirmToken);
            return;
        }
        if (snapshot == null) {
            return;
        }
        var diff = new ArrayList<Map<String, Object>>();
        for (var entry : computed.entrySet()) {
            var trial = snapshot.getValues().get(entry.getKey());
            if (!sameValue(trial, entry.getValue())) {
                var item = new LinkedHashMap<String, Object>();
                item.put("fieldKey", entry.getKey());
                item.put("trialValue", trial);
                item.put("value", entry.getValue());
                diff.add(item);
            }
        }
        if (diff.isEmpty()) {
            return;
        }
        //审计：试算值与提交值不一致（拦截一次，用户确认后放行）
        log.warn("[CALC-DIFF] modelId={}, recordId={}, fields={}",
                snapshot.getModelId(), snapshot.getRecordId(), diff.size());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("message", "计算值与试算结果不一致，请确认后提交");
        payload.put("items", diff);
        //消息体直接承载 JSON 载荷：绕开默认的占位符格式化（载荷内的花括号会被当成占位符）
        var exception = new BusinessException("计算值已变化", "计算值与试算结果不一致，请确认后提交");
        exception.setCode(ERR_CALC_DIFF);
        exception.setMsg(JsonUtils.serialize(payload));
        throw exception;
    }

    /**
     * 值比较（以 JSON 文本口径比较，避免 BigDecimal 与数值类型差异造成误报）
     *
     * @param left  左侧值
     * @param right 右侧值
     * @return true=等价
     */
    private boolean sameValue(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        return JsonUtils.serialize(left).equals(JsonUtils.serialize(right));
    }

    /**
     * 校验当前用户对计算接口所指模型的访问权：分享上下文只允许试算且模型须在分享页声明集内；
     * 普通上下文按业务动态权限码校验（重算属写操作，要求流程编辑权），避免任意登录用户越权读写
     *
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID（可空，新增态试算无行）
     * @param write    true=重算写库
     */
    private void checkCalcAccess(Long modelId, Long recordId, boolean write) {
        if (AuthSupport.isShareContext()) {
            AssertUtils.isFalse(write, "分享页面不支持重算写库");
            var grants = dynamicPageService.getShareGrants(AuthSupport.getSharePageId());
            AssertUtils.isTrue(grants.getModelIds().contains(modelId), "分享页面无权访问该模型数据");
            return;
        }
        var businessId = dataService.getBusinessIdByModel(modelId);
        if (write) {
            var perm = Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT);
            if (!AuthSupport.hasPerm(perm)) {
                throw new PermissionException(perm);
            }
            return;
        }
        if (AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_PAGE))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_START))
                || AuthSupport.hasPerm(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_FLOW_EDIT))
                || (recordId != null && flowQueryService.isDataParticipant(modelId, recordId))) {
            return;
        }
        throw new PermissionException(Perms.bizDataPerm(businessId, Perms.BIZ_PERM_TYPE_GET));
    }

    /**
     * 读取业务数据行（含解密与数组反序列化）
     *
     * @param modelId  数据模型ID
     * @param recordId 业务数据行ID
     * @return 数据行；不存在为 null
     */
    private Map<String, Object> readRow(Long modelId, Long recordId) {
        if (recordId == null) {
            return null;
        }
        var filter = new BizDataFilter();
        filter.setField("id");
        filter.setOp(BizDataFilterOp.eq);
        filter.setValue(recordId);
        var rows = dataService.readRows(modelId, List.of(filter), null, 0, 1);
        return ListUtils.isEmpty(rows) ? null : rows.getFirst();
    }

    /**
     * 追加读时计算失败标记（前端按此提示「展示值暂不可用」）
     *
     * @param row     数据行
     * @param def     计算定义
     * @param message 失败原因
     */
    private void appendWarning(Map<String, Object> row, BizCalcFieldDef def, String message) {
        var warnings = row.get("__calcWarnings");
        if (!(warnings instanceof List<?>)) {
            warnings = new ArrayList<>();
            row.put("__calcWarnings", warnings);
        }
        @SuppressWarnings("unchecked")
        var list = (List<Object>) warnings;
        var item = new LinkedHashMap<String, Object>();
        item.put("fieldKey", def.fieldKey());
        item.put("name", def.name());
        item.put("message", message);
        list.add(item);
    }

    /**
     * 解析计算配置 JSON（空/非法按空配置，非法由保存校验拦截）
     *
     * @param field    字段行
     * @param fieldKey 字段键（报错定位）
     * @return 计算配置
     */
    private BizCalcConfig parseConfig(SysBizDataModelFieldEntity field, String fieldKey) {
        if (StringUtils.isEmpty(field.getCalcConfig())) {
            return new BizCalcConfig();
        }
        try {
            BizCalcConfig config = JsonUtils.deserialize(field.getCalcConfig(), BizCalcConfig.class);
            return config == null ? new BizCalcConfig() : config;
        } catch (Exception e) {
            throw new ArgumentException("计算字段[" + fieldKey + "]的配置不是合法 JSON");
        }
    }

    /**
     * 是否启用计算字段
     *
     * @param field 字段行
     * @return true=启用计算
     */
    private boolean isCalcField(SysBizDataModelFieldEntity field) {
        return Boolean.TRUE.equals(field.getCalcEnabled()) && StringUtils.isNotEmpty(field.getCalcType());
    }

    /**
     * 提取公式变量（标识符 ∩ 字段键；保留字/内置变量/数字字面量不计）
     *
     * @param expression 公式表达式
     * @return 变量集合
     */
    private Set<String> formulaVariables(String expression) {
        var variables = new LinkedHashSet<String>();
        var matcher = IDENTIFIER.matcher(expression);
        while (matcher.find()) {
            var token = matcher.group();
            if (RESERVED_WORDS.contains(token) || BUILTIN_VARS.contains(token)) {
                continue;
            }
            variables.add(token);
        }
        return variables;
    }

    /**
     * 依赖排序：表达式变量 + 显式依赖中指向其他计算字段的边；有环抛业务异常并给出循环路径
     *
     * @param defs 计算定义（乱序）
     * @return 依赖顺序的定义列表
     */
    private List<BizCalcFieldDef> sortByDependency(List<BizCalcFieldDef> defs) {
        var byKey = new LinkedHashMap<String, BizCalcFieldDef>();
        defs.forEach(def -> byKey.put(def.fieldKey(), def));
        var deps = new LinkedHashMap<String, Set<String>>();
        for (var def : defs) {
            var set = new LinkedHashSet<String>();
            if (CALC_FORMULA.equalsIgnoreCase(def.calcType())
                    && StringUtils.isNotEmpty(def.config().getExpression())) {
                for (var name : formulaVariables(def.config().getExpression())) {
                    if (byKey.containsKey(name)) {
                        set.add(name);
                    }
                }
            }
            if (ListUtils.isNotEmpty(def.config().getDeps())) {
                for (var name : def.config().getDeps()) {
                    if (byKey.containsKey(name)) {
                        set.add(name);
                    }
                }
            }
            set.remove(def.fieldKey());
            deps.put(def.fieldKey(), set);
        }
        var ordered = new ArrayList<BizCalcFieldDef>(defs.size());
        var visited = new HashSet<String>();
        var visiting = new LinkedHashSet<String>();
        for (var def : defs) {
            visit(def.fieldKey(), byKey, deps, visited, visiting, ordered);
        }
        return ordered;
    }

    /**
     * 深度优先访问（检测依赖环）
     *
     * @param key      当前字段键
     * @param byKey    定义索引
     * @param deps     依赖表
     * @param visited  已完成
     * @param visiting 当前路径
     * @param ordered  排序结果
     */
    private void visit(String key, Map<String, BizCalcFieldDef> byKey, Map<String, Set<String>> deps,
                       Set<String> visited, LinkedHashSet<String> visiting, List<BizCalcFieldDef> ordered) {
        if (visited.contains(key)) {
            return;
        }
        if (!visiting.add(key)) {
            throw new ArgumentException("计算字段存在循环依赖：" + String.join(" → ", visiting) + " → " + key);
        }
        for (var dep : deps.getOrDefault(key, Set.of())) {
            visit(dep, byKey, deps, visited, visiting, ordered);
        }
        visiting.remove(key);
        visited.add(key);
        var def = byKey.get(key);
        if (def != null) {
            ordered.add(def);
        }
    }

    @Override
    public List<BizCalcMonitorItemDTO> traceSummary(BizQueryMonitorQuery query) {
        AssertUtils.notNull(query, "监控查询参数不能为空");
        var end = query.getEndTime() == null ? LocalDateTime.now() : query.getEndTime();
        var start = query.getStartTime() == null ? end.minusHours(MONITOR_WINDOW_HOURS) : query.getStartTime();
        AssertUtils.isFalse(start.isAfter(end), "开始时间不能晚于结束时间");
        AssertUtils.isTrue(Duration.between(start, end).toDays() <= MONITOR_MAX_SPAN_DAYS,
                "监控时间跨度不能超过" + MONITOR_MAX_SPAN_DAYS + "天");

        var rows = db.queryable(SysBizCalcTraceEntity.class)
                .where(t -> {
                    t.createTime().ge(start);
                    t.createTime().le(end);
                    if (query.getModelId() != null) {
                        t.modelId().eq(query.getModelId());
                    }
                })
                .orderBy(t -> t.id().desc())
                .limit(0, MONITOR_MAX_ROWS)
                .toList();

        var byKey = new LinkedHashMap<String, MonitorAccumulator>();
        for (var row : rows) {
            var key = row.getModelId() + "|" + row.getFieldKey() + "|" + row.getStage();
            var acc = byKey.computeIfAbsent(key,
                    _ -> new MonitorAccumulator(row.getModelId(), row.getFieldKey(), row.getStage()));
            var cost = row.getCostMs() == null ? 0 : row.getCostMs();
            acc.calls++;
            acc.sumMs += cost;
            acc.maxMs = Math.max(acc.maxMs, cost);
            if (!CALC_STATUS_SUCCESS.equals(row.getStatus())) {
                acc.failures++;
            }
        }

        var items = new ArrayList<BizCalcMonitorItemDTO>(byKey.size());
        for (var acc : byKey.values()) {
            var item = new BizCalcMonitorItemDTO();
            item.setModelId(acc.modelId);
            item.setFieldKey(acc.fieldKey);
            item.setStage(acc.stage);
            item.setCalls(acc.calls);
            item.setFailures(acc.failures);
            item.setAvgMs(acc.calls == 0 ? 0L : acc.sumMs / acc.calls);
            item.setMaxMs(acc.maxMs);
            items.add(item);
        }
        return items;
    }

    /**
     * 计算监控聚合容器（模型 + 字段 + 阶段）
     */
    private static final class MonitorAccumulator {
        /**
         * 数据模型ID
         */
        private final Long modelId;
        /**
         * 字段标识
         */
        private final String fieldKey;
        /**
         * 触发阶段
         */
        private final String stage;
        /**
         * 计算次数
         */
        private long calls;
        /**
         * 失败次数
         */
        private long failures;
        /**
         * 累计耗时（毫秒）
         */
        private long sumMs;
        /**
         * 最大耗时（毫秒）
         */
        private long maxMs;

        /**
         * 构造聚合容器
         *
         * @param modelId  数据模型ID
         * @param fieldKey 字段标识
         * @param stage    触发阶段
         */
        private MonitorAccumulator(Long modelId, String fieldKey, String stage) {
            this.modelId = modelId;
            this.fieldKey = fieldKey;
            this.stage = stage;
        }
    }

    /**
     * 数据来源摘要（留痕展示用）
     *
     * @param def 计算定义
     * @return 来源摘要
     */
    private String sourceOf(BizCalcFieldDef def) {
        var config = def.config();
        return switch (def.calcType().toUpperCase()) {
            case CALC_FORMULA -> "FORMULA:" + config.getExpression();
            case CALC_LOOKUP -> "LOOKUP:" + config.getRefModelId() + "." + config.getValueField();
            case CALC_EXTERNAL -> "EXTERNAL:" + config.getApiId();
            case CALC_SCRIPT -> "SCRIPT:" + config.getScriptId();
            default -> def.calcType();
        };
    }

    /**
     * 根异常信息（去掉包装前缀）
     *
     * @param e 异常
     * @return 可读原因
     */
    private static String rootMessage(Throwable e) {
        var current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return StringUtils.isEmpty(current.getMessage()) ? current.getClass().getSimpleName() : current.getMessage();
    }

    /**
     * 行 ID 归一（读时计算留痕归属）
     *
     * @param value 值
     * @return 行 ID；非法为 null
     */
    private static Long idOf(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
