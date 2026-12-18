package com.openloom.core.service.impl.bizQuery;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.date.DateUtil;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizQuery.*;
import com.openloom.core.excel.model.MediaCell;
import com.openloom.core.excel.write.CellWriteHook;
import com.openloom.core.excel.write.ExcelSheet;
import com.openloom.core.excel.write.ExcelWorkbook;
import com.openloom.core.excel.write.SheetWriteHook;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.query.BizLookupResult;
import com.openloom.core.query.BizPageResult;
import com.openloom.core.query.LookupTreeAssembler;
import com.openloom.core.query.QueryScriptExecutor;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizQuery.IBizQueryPlanService;
import com.openloom.core.service.bizQuery.IBizQueryRunLogService;
import com.openloom.core.service.bizQuery.IBizQueryScriptService;
import com.openloom.core.service.bizQuery.IBizQueryService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.excel.ExcelUtils;
import lombok.extern.slf4j.XSlf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import tools.jackson.core.type.TypeReference;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.Clob;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.*;

/**
 * 统一业务读服务实现：按查询方案分派模型直查 / 查询脚本 / 钩子加工，存量无方案请求行为完全不变。
 * <p>显式失败原则：方案指向脚本/钩子但能力未启用、脚本未发布、能力声明不满足时直接报错，
 * 绝不静默回落模型直查；钩子异常同样直接抛出，不回落模型直查。</p>
 * <p>结果行统一走后处理管线（解密/人名/流程列/引用回填），脚本行与模型行走同一套 stage；
 * 被引用模型配置了按标识批量脚本时，引用属性由脚本结果覆盖回填（R3）。</p>
 * <p>运行日志：脚本/钩子方式每次调用落一行（用于调用量与版本分布），模型方式仅落失败、慢查询与内存分页触顶；
 * 日志写入失败不影响业务。</p>
 */
@Component
@Valid
@XSlf4j
public class BizQueryService implements IBizQueryService {
    /**
     * 导出游标每次从数据库获取的行数（真流式依赖驱动支持，MySQL 需 URL 带 useCursorFetch）
     */
    private static final int EXPORT_FETCH_SIZE = 1000;
    /**
     * 导出每批处理的行数（游标回调与脚本结果切批共用，逐批走后处理管线并写入工作簿）
     */
    private static final int EXPORT_CHUNK_SIZE = 1000;
    /**
     * 导出临时文件前缀（写入 java.io.tmpdir，移交文件服务后即删除）
     */
    private static final String EXPORT_TEMP_PREFIX = "biz_export_";
    /**
     * 钩子返回的查询键白名单（其余键一律不生效，避免钩子越权改动查询上下文）
     */
    static final Set<String> HOOK_QUERY_KEYS = Set.of("filters", "orders", "keyword", "pageNum", "pageSize", "params");
    /**
     * 钩子可覆盖的每页行数上限（防止钩子把列表放大成全量通道）
     */
    static final int HOOK_MAX_PAGE_SIZE = 500;
    /**
     * 查询参数中承载关键字的键（列表检索由 filters 承担，关键字仅透传给脚本/钩子）
     */
    private static final String KEYWORD_PARAM = "keyword";
    /**
     * 图片列列宽（像素）：与图片锚点排版共用，保证内嵌图片不越出单元格
     */
    static final int EXPORT_IMAGE_COLUMN_PX = 200;
    /**
     * 单张内嵌图片的最大显示高度（像素）
     */
    static final int EXPORT_IMAGE_HEIGHT_PX = 72;
    /**
     * 同一单元格内多图之间的横向间距（像素）
     */
    static final int EXPORT_IMAGE_GAP_PX = 4;
    /**
     * 图片在单元格内的上下左右留白（像素）
     */
    static final int EXPORT_IMAGE_PADDING_PX = 4;
    /**
     * 内嵌图片的字节上限，超过则降级为下载链接（避免单次导出把工作簿撑爆）
     */
    static final long EXPORT_IMAGE_MAX_BYTES = 5L * 1024 * 1024;
    /**
     * 单次导出内图片字节缓存条目上限（LRU，同一文件在多行出现时只读一次）
     */
    private static final int EXPORT_IMAGE_CACHE_SIZE = 32;
    /**
     * 单次导出内文件名称缓存条目上限（LRU，避免逐行回表）
     */
    private static final int EXPORT_FILE_NAME_CACHE_SIZE = 256;
    /**
     * 附件列列宽（像素）：文件名较长且多文件换行展示
     */
    static final int EXPORT_FILE_COLUMN_PX = 300;
    /**
     * 含图行的行高（磅），与图片最大显示高度 + 上下留白对应
     */
    static final float EXPORT_IMAGE_ROW_POINTS = 60F;
    /**
     * 文件列单行文本所需行高（磅）与行高上限（磅）
     */
    private static final float EXPORT_TEXT_LINE_POINTS = 15F;
    private static final float EXPORT_TEXT_MAX_POINTS = 90F;

    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizQueryPlanService bizQueryPlanService;
    @Inject
    private IBizQueryScriptService bizQueryScriptService;
    @Inject
    private QueryScriptExecutor queryScriptExecutor;
    @Inject
    private IBizQueryRunLogService bizQueryRunLogService;
    @Inject
    private BizModelMetaService metaService;
    @Inject
    private IConfigService configService;
    @Inject
    private IFileService fileService;

    /**
     * 分页读取业务数据（planId 为空或方案为模型方式时走原有模型直查链路）
     *
     * @param query 分页查询条件
     * @return 分页结果（脚本方式附带总数语义、能力声明与告警）
     */
    @Override
    public EasyPageResult<Map<String, Object>> page(@Validated @NotNull(message = "查询参数不能为空") BizDataPageQuery query) {
        var trace = new RunTrace(query.getModelId(), SCENE_LIST);
        long start = System.nanoTime();
        try {
            var result = doPage(query, trace);
            int rowCount = result.getData() == null ? 0 : result.getData().size();
            writeRunLog(trace, start, rowCount, totalModeOf(result), true, null);
            return result;
        } catch (RuntimeException e) {
            writeRunLog(trace, start, 0, null, false, errorSummary(e));
            throw e;
        }
    }

    /**
     * 分页取数主流程（按方案分派；导出复用同一入口取数，避免二次实现）
     *
     * @param query 分页查询条件
     * @param trace 运行轨迹（记录方案/方式/脚本版本供日志使用）
     * @return 分页结果
     */
    private EasyPageResult<Map<String, Object>> doPage(BizDataPageQuery query, RunTrace trace) {
        //读时计算字段（C3）只有展示值：任何取数方式都不允许拿它筛选/排序（模型方式无列、脚本方式语义不可信）
        assertNoReadTimeFields(query.getModelId(), "筛选或排序",
                filterOrderFields(query.getFilters(), query.getOrders()));
        if (query.getPlanId() == null) {
            return modelPage(query, false);
        }
        var plan = resolvePlan(query.getPlanId(), query.getModelId());
        trace.plan = plan;
        trace.mode = plan.getMode();
        AssertUtils.isTrue(SCENE_LIST.equals(plan.getScene()),
                "查询方案[" + plan.getName() + "]的读场景不适用于列表分页");
        if (MODE_MODEL.equals(plan.getMode())) {
            return modelPage(query, true);
        }
        if (MODE_SCRIPT.equals(plan.getMode())) {
            return scriptPage(query, plan, trace);
        }
        if (MODE_HOOK.equals(plan.getMode())) {
            return hookPage(query, plan, trace);
        }
        throw new BusinessException(ERR_QUERY_DENIED,
                "查询方案[" + plan.getName() + "]的取数方式[" + plan.getMode() + "]尚未启用");
    }

    /**
     * 读时计算字段（C3）键集合：值每次读取现算、不落库，库内没有可信列
     *
     * @param modelId 数据模型ID
     * @return 读时计算字段键集合（无则空集）
     */
    private Set<String> readTimeFields(Long modelId) {
        var meta = modelId == null ? null : metaService.getMeta(modelId);
        if (meta == null || meta.getFields() == null) {
            return Set.of();
        }
        return meta.getFields().stream()
                .filter(BizQueryService::isReadTimeField)
                .map(SysBizDataModelFieldEntity::getFieldKey)
                .collect(Collectors.toSet());
    }

    /**
     * 是否读时计算字段（C3）
     *
     * @param field 模型字段元数据
     * @return true 表示读时计算
     */
    private static boolean isReadTimeField(SysBizDataModelFieldEntity field) {
        //与写入侧同口径：计算开启且已配置计算方式，存储方式为读时计算
        return Boolean.TRUE.equals(field.getCalcEnabled())
                && StringUtils.isNotEmpty(field.getCalcType())
                && CALC_STORAGE_READ_TIME.equalsIgnoreCase(field.getCalcStorage());
    }

    /**
     * 读时计算字段使用校验：命中即拒绝（筛选/排序/导出/关键字/聚合都没有可用值）
     *
     * @param modelId 数据模型ID
     * @param action  使用场景（提示文案）
     * @param fields  参与该场景的字段键
     */
    private void assertNoReadTimeFields(Long modelId, String action, Collection<String> fields) {
        if (fields == null || fields.isEmpty()) {
            return;
        }
        var readTime = readTimeFields(modelId);
        if (readTime.isEmpty()) {
            return;
        }
        var hit = fields.stream().filter(readTime::contains).distinct().toList();
        denyIf(!hit.isEmpty(), "读时计算字段[" + String.join("、", hit) + "]不落库，不能用于" + action);
    }

    /**
     * 提取筛选与排序涉及的字段键
     *
     * @param filters 筛选条件（可为空）
     * @param orders  排序条件（可为空）
     * @return 字段键列表
     */
    private static List<String> filterOrderFields(List<BizDataFilter> filters, List<BizDataOrder> orders) {
        var fields = new ArrayList<String>();
        if (filters != null) {
            filters.forEach(filter -> fields.add(filter.getField()));
        }
        if (orders != null) {
            orders.forEach(order -> fields.add(order.getField()));
        }
        return fields;
    }

    /**
     * 拆分逗号分隔的字段键清单（导出列）
     *
     * @param columns 逗号分隔文本
     * @return 字段键列表（空文本返回空列表）
     */
    private static List<String> splitColumns(String columns) {
        return StringUtils.isEmpty(columns) ? List.of()
                : Arrays.stream(columns.split(",")).map(String::trim).filter(item -> !item.isEmpty()).toList();
    }

    /**
     * 模型直查分页：平台注入条件与服务端筛选合并后交给库内查询（字段校验由库内查询负责）
     *
     * @param query            分页查询条件
     * @param withPlanBackfill 是否执行方案级引用回填（有方案时与存量行为一致：引用属性可被按标识脚本覆盖）
     * @return 分页结果（已走后处理管线）
     */
    private EasyPageResult<Map<String, Object>> modelPage(BizDataPageQuery query, boolean withPlanBackfill) {
        var result = bizDataService.page(mergeInjectedFilters(query));
        if (withPlanBackfill) {
            applyPlanRefBackfill(query.getModelId(), result.getData());
        }
        return result;
    }

    /**
     * 脚本方式分页：执行脚本 → 后处理管线 → 引用回填 → 平台注入条件校验
     *
     * @param query 分页查询条件
     * @param plan  列表查询方案
     * @param trace 运行轨迹
     * @return 分页结果（注入条件丢弃行时总数语义降为估算并追加告警）
     */
    private EasyPageResult<Map<String, Object>> scriptPage(BizDataPageQuery query, BizQueryPlanDTO plan, RunTrace trace) {
        var script = requireScript(plan);
        //注入条件随请求下发给脚本（同字段覆盖语义），脚本结果回来后仍按原始注入条件二次校验，防止脚本忽略条件越权
        var scriptResult = queryScriptExecutor.execute(plan, script, mergeInjectedFilters(query));
        trace.scriptId = script.getId();
        trace.scriptVersion = scriptResult.getScriptVersion();
        bizDataService.applyRowPipeline(query.getModelId(), scriptResult.getRows());
        applyPlanRefBackfill(query.getModelId(), scriptResult.getRows());
        var filtered = filterInjectedRows(scriptResult.getRows(), query.getInjectedFilters(),
                scriptResult.getWarnings(), scriptResult.getTotalMode());
        return new BizPageResult(scriptResult.getTotal(), filtered.rows(), filtered.totalMode(),
                filtered.warnings(), plan.getCapabilities());
    }

    /**
     * 钩子方式分页：查询前钩子加工条件 → 既有模型直查 → 后处理 → 查询后钩子 → 注入条件校验 → 可见字段投影
     * <p>钩子异常直接抛出，不回落模型直查；两个钩子都缺失时拒绝。</p>
     *
     * @param query 分页查询条件
     * @param plan  钩子方式的列表查询方案
     * @param trace 运行轨迹
     * @return 分页结果（总数语义为精确，注入条件丢弃行时降为估算）
     */
    private EasyPageResult<Map<String, Object>> hookPage(BizDataPageQuery query, BizQueryPlanDTO plan, RunTrace trace) {
        if (plan.getBeforeHookId() == null && plan.getAfterHookId() == null) {
            throw new BusinessException(ERR_QUERY_DENIED, "钩子方式至少要配置一个钩子脚本");
        }
        var effective = query;
        if (plan.getBeforeHookId() != null) {
            var beforeHook = bizQueryScriptService.getPublished(plan.getBeforeHookId());
            trace.scriptId = beforeHook.getId();
            trace.scriptVersion = beforeHook.getCurrentVersion();
            var hookResult = queryScriptExecutor.executeHook(plan, beforeHook, beforeHookInput(query, true));
            effective = hookOverrides(query, hookResult);
            assertHookFields(query.getModelId(), hookResult, effective);
        }

        var modelResult = modelPage(effective, true);
        var rows = modelResult.getData();
        if (plan.getAfterHookId() != null) {
            var afterHook = bizQueryScriptService.getPublished(plan.getAfterHookId());
            trace.scriptId = afterHook.getId();
            trace.scriptVersion = afterHook.getCurrentVersion();
            rows = afterHookRows(plan, afterHook, query.getModelId(), rows, modelResult.getTotal());
        }

        var filtered = filterInjectedRows(rows, query.getInjectedFilters(), List.of(), TOTAL_EXACT);
        var projected = projectVisibleRows(query.getModelId(), filtered.rows());
        return new BizPageResult(modelResult.getTotal(), projected, filtered.totalMode(),
                filtered.warnings(), plan.getCapabilities());
    }

    /**
     * 组装查询前钩子入参（不允许包含模型以外的敏感列；平台注入条件已与筛选条件合并）
     *
     * @param query 分页查询条件
     * @param paged 是否分页场景（导出不分页，不传页码与每页行数）
     * @return 钩子入参（modelCode 由执行器补齐；分页场景额外含 pageNum/pageSize）
     */
    private static Map<String, Object> beforeHookInput(BizDataPageQuery query, boolean paged) {
        var effective = mergeInjectedFilters(query);
        var input = new LinkedHashMap<String, Object>(paged ? 6 : 4);
        input.put("filters", QueryScriptExecutor.toFilterMaps(effective.getFilters()));
        input.put("orders", QueryScriptExecutor.toOrderMaps(effective.getOrders()));
        input.put("keyword", keywordOf(effective));
        if (paged) {
            input.put("pageNum", effective.getPageNum());
            input.put("pageSize", effective.getPageSize());
        }
        input.put("params", effective.getParams() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(effective.getParams()));
        return input;
    }

    /**
     * 把查询前钩子返回的允许键覆盖到查询副本上（不修改原请求对象）
     * <p>允许键仅 filters/orders/keyword/pageNum/pageSize/params；pageSize 夹到 1..500，pageNum 不小于 1；
     * keyword 落到查询参数的 keyword 键（模型直查不消费，脚本/钩子可读）。</p>
     *
     * @param source     原分页查询
     * @param hookResult 查询前钩子返回值（null 或空 Map 表示不覆盖）
     * @return 覆盖后的查询副本
     */
    static BizDataPageQuery hookOverrides(BizDataPageQuery source, Map<String, Object> hookResult) {
        var effective = copyPageQuery(source);
        if (hookResult == null || hookResult.isEmpty()) {
            return effective;
        }
        if (hookResult.containsKey("filters")) {
            effective.setFilters(parseHookFilters(hookResult.get("filters")));
        }
        if (hookResult.containsKey("orders")) {
            effective.setOrders(parseHookOrders(hookResult.get("orders")));
        }
        var hookPageNum = asInt(hookResult.get("pageNum"));
        if (hookPageNum != null) {
            effective.setPageNum(Math.max(1, hookPageNum));
        }
        var hookPageSize = asInt(hookResult.get("pageSize"));
        if (hookPageSize != null) {
            effective.setPageSize(Math.clamp(hookPageSize, 1, HOOK_MAX_PAGE_SIZE));
        }
        if (hookResult.get("params") instanceof Map<?, ?> params) {
            var merged = effective.getParams() == null ? new LinkedHashMap<String, Object>()
                    : new LinkedHashMap<>(effective.getParams());
            params.forEach((key, value) -> merged.put(String.valueOf(key), value));
            effective.setParams(merged);
        }
        if (hookResult.containsKey(KEYWORD_PARAM)) {
            var merged = effective.getParams() == null ? new LinkedHashMap<String, Object>()
                    : new LinkedHashMap<>(effective.getParams());
            var keyword = hookResult.get(KEYWORD_PARAM);
            if (keyword == null) {
                merged.remove(KEYWORD_PARAM);
            } else {
                merged.put(KEYWORD_PARAM, String.valueOf(keyword));
            }
            effective.setParams(merged);
        }
        return effective;
    }

    /**
     * 把钩子返回的数值（数字或数字文本）解析为整数
     *
     * @param raw 钩子返回值
     * @return 整数值（无法解析时为 null，按未覆盖处理）
     */
    private static Integer asInt(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析钩子返回的筛选条件（结构同脚本可读的 filters：field/op/value/value2）
     *
     * @param raw 钩子返回的原始值
     * @return 筛选条件列表（null 视为清空）
     */
    private static List<BizDataFilter> parseHookFilters(Object raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        denyIf(!(raw instanceof List<?>), "钩子返回了不可用的过滤条件（filters 必须是数组）");
        var filters = new ArrayList<BizDataFilter>();
        for (var item : (List<?>) raw) {
            denyIf(!(item instanceof Map<?, ?>), "钩子返回了不可用的过滤条件（元素必须是对象）");
            var source = (Map<?, ?>) item;
            var field = source.get("field");
            denyIf(field == null || String.valueOf(field).isBlank(), "钩子返回了不可用的过滤字段");
            var filter = new BizDataFilter();
            filter.setField(String.valueOf(field));
            filter.setOp(parseHookOp(source.get("op")));
            filter.setValue(source.get("value"));
            filter.setValue2(source.get("value2"));
            filters.add(filter);
        }
        return filters;
    }

    /**
     * 解析钩子返回的过滤算子（缺省 eq，非法值拒绝）
     *
     * @param raw 算子文本
     * @return 过滤算子
     */
    private static BizDataFilterOp parseHookOp(Object raw) {
        if (raw == null) {
            return BizDataFilterOp.eq;
        }
        try {
            return BizDataFilterOp.valueOf(String.valueOf(raw));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ERR_QUERY_DENIED, "钩子返回了不可用的过滤算子[" + raw + "]");
        }
    }

    /**
     * 解析钩子返回的排序条件（结构同脚本可读的 orders：field/dir）
     *
     * @param raw 钩子返回的原始值
     * @return 排序条件列表（null 视为清空）
     */
    private static List<BizDataOrder> parseHookOrders(Object raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        denyIf(!(raw instanceof List<?>), "钩子返回了不可用的排序条件（orders 必须是数组）");
        var orders = new ArrayList<BizDataOrder>();
        for (var item : (List<?>) raw) {
            denyIf(!(item instanceof Map<?, ?>), "钩子返回了不可用的排序条件（元素必须是对象）");
            var source = (Map<?, ?>) item;
            var field = source.get("field");
            denyIf(field == null || String.valueOf(field).isBlank(), "钩子返回了不可用的排序字段");
            var dir = source.get("dir") == null ? "asc" : String.valueOf(source.get("dir"));
            denyIf(!"asc".equalsIgnoreCase(dir) && !"desc".equalsIgnoreCase(dir),
                    "钩子返回了不可用的排序方向[" + dir + "]");
            var order = new BizDataOrder();
            order.setField(String.valueOf(field));
            order.setDir(dir);
            orders.add(order);
        }
        return orders;
    }

    /**
     * 条件成立即按查询拒绝（609）抛出业务异常
     *
     * @param condition 是否拒绝
     * @param message   拒绝原因
     */
    private static void denyIf(boolean condition, String message) {
        if (condition) {
            throw new BusinessException(ERR_QUERY_DENIED, message);
        }
    }

    /**
     * 校验钩子覆盖的筛选/排序字段仍在模型字段白名单内（越界即拒绝，不允许钩子扩大可查字段）
     *
     * @param modelId    数据模型ID
     * @param hookResult 查询前钩子返回值
     * @param effective  覆盖后的查询条件
     */
    private void assertHookFields(Long modelId, Map<String, Object> hookResult, BizDataPageQuery effective) {
        var allowed = hookFieldKeys(modelId);
        if (hookResult.containsKey("filters") && effective.getFilters() != null) {
            for (var filter : effective.getFilters()) {
                denyIf(!allowed.contains(filter.getField()), "钩子返回了不可用的过滤字段[" + filter.getField() + "]");
            }
        }
        if (hookResult.containsKey("orders") && effective.getOrders() != null) {
            for (var order : effective.getOrders()) {
                denyIf(!allowed.contains(order.getField()), "钩子返回了不可用的排序字段[" + order.getField() + "]");
            }
        }
    }

    /**
     * 钩子可用的筛选/排序字段集合：模型字段键 + 唯一标识 + 流程伪字段
     *
     * @param modelId 数据模型ID
     * @return 字段键集合
     */
    private Set<String> hookFieldKeys(Long modelId) {
        var keys = new LinkedHashSet<String>();
        keys.add(Entity.Fields.id);
        keys.add(FLOW_FIELD_STATE);
        keys.add(FLOW_FIELD_CURRENT_NODE);
        var meta = metaService.getMeta(modelId);
        if (meta != null) {
            for (var field : meta.getFields()) {
                keys.add(field.getFieldKey());
            }
        }
        return keys;
    }

    /**
     * 执行查询后钩子并取回加工后的行（未返回 rows 时保持原行）
     *
     * @param plan    查询方案
     * @param hook    已发布的查询后钩子脚本
     * @param modelId 数据模型ID
     * @param rows    后处理后的数据行
     * @param total   模型直查总数（导出按批处理时无全量总数，传 null 不注入该键）
     * @return 钩子加工后的数据行
     */
    private List<Map<String, Object>> afterHookRows(BizQueryPlanDTO plan, BizQueryScriptDTO hook, Long modelId,
                                                    List<Map<String, Object>> rows, Long total) {
        var input = new LinkedHashMap<String, Object>(2);
        input.put("rows", rows);
        if (total != null) {
            input.put("total", total);
        }
        var result = queryScriptExecutor.executeHook(plan, hook, input);
        if (!result.containsKey("rows") || result.get("rows") == null) {
            return rows;
        }
        denyIf(!(result.get("rows") instanceof List<?>), "钩子返回的行必须是 List<Map>");
        var list = (List<?>) result.get("rows");
        var hookRows = new ArrayList<Map<String, Object>>(list.size());
        for (var item : list) {
            denyIf(!(item instanceof Map<?, ?>), "钩子返回的行必须是 List<Map>");
            var source = (Map<?, ?>) item;
            var row = new LinkedHashMap<String, Object>(source.size());
            for (var entry : source.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            hookRows.add(row);
        }
        return hookRows;
    }

    /**
     * 按模型可见字段投影钩子结果行（防钩子新增列泄露；保留后处理管线的合成展示列与引用属性列）
     *
     * @param modelId 数据模型ID
     * @param rows    钩子加工后的数据行
     * @return 投影后的数据行
     */
    private List<Map<String, Object>> projectVisibleRows(Long modelId, List<Map<String, Object>> rows) {
        if (ListUtils.isEmpty(rows)) {
            return rows;
        }
        var meta = metaService.getMeta(modelId);
        if (meta == null) {
            return rows;
        }
        var allowed = visibleRowKeys(meta);
        var projected = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            var out = new LinkedHashMap<String, Object>(row.size());
            for (var entry : row.entrySet()) {
                var key = entry.getKey();
                if (key == null) {
                    continue;
                }
                if (allowed.contains(key) || isRefAttrKey(key, allowed)) {
                    out.put(key, entry.getValue());
                }
            }
            projected.add(out);
        }
        return projected;
    }

    /**
     * 引用属性合成键判定（形如 字段键$属性键，前缀必须是可见字段）
     *
     * @param key     行键
     * @param allowed 可见字段键集合
     * @return true=保留
     */
    private static boolean isRefAttrKey(String key, Set<String> allowed) {
        int index = key.indexOf(BizDesignFieldConstants.REF_ATTR_SEPARATOR);
        return index > 0 && allowed.contains(key.substring(0, index));
    }

    /**
     * 行投影可见字段集合：id + 模型字段（排除内部状态列）+ 后处理合成列
     *
     * @param meta 模型元数据
     * @return 可见字段键集合
     */
    private static Set<String> visibleRowKeys(ModelMeta meta) {
        var keys = new LinkedHashSet<String>();
        keys.add(Entity.Fields.id);
        keys.addAll(PIPELINE_SYNTHETIC_COLUMNS);
        for (var field : meta.getFields()) {
            if (!READ_HIDDEN_COLUMNS.contains(field.getFieldKey())) {
                keys.add(field.getFieldKey());
            }
        }
        return keys;
    }

    /**
     * 平台注入条件逐行校验：脚本/钩子结果回来后丢弃不匹配行（平台侧强制，脚本无法绕过）
     *
     * @param rows      数据行
     * @param injected  平台注入条件
     * @param warnings  原告警
     * @param totalMode 原总数语义
     * @return 过滤后的行、告警与总数语义（丢弃行时追加告警并降为估算）
     */
    private static FilteredRows filterInjectedRows(List<Map<String, Object>> rows, List<BizDataFilter> injected,
                                                   List<String> warnings, String totalMode) {
        var mergedWarnings = warnings == null ? new ArrayList<String>() : new ArrayList<>(warnings);
        if (ListUtils.isEmpty(injected) || ListUtils.isEmpty(rows)) {
            return new FilteredRows(rows, mergedWarnings, totalMode);
        }
        var kept = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            if (matchesInjectedFilters(row, injected)) {
                kept.add(row);
            }
        }
        int dropped = rows.size() - kept.size();
        if (dropped <= 0) {
            return new FilteredRows(rows, mergedWarnings, totalMode);
        }
        mergedWarnings.add("平台注入条件过滤掉" + dropped + "行");
        return new FilteredRows(kept, mergedWarnings, TOTAL_ESTIMATED);
    }

    /**
     * 方案是否允许导出：能力声明为 null 表示未声明（不限制），声明了但不含导出则拒绝
     *
     * @param capabilities 方案能力声明
     * @return true=允许导出
     */
    static boolean exportAllowed(List<String> capabilities) {
        return capabilities == null || capabilities.contains(CAP_EXPORT);
    }

    /**
     * 解析导出列：请求列非空即以请求为准（导出设置弹窗的勾选只对本次生效），否则回退方案导出列；
     * 两者都为空时由表头解析回退模型全部可导出字段
     *
     * @param planColumns    方案导出列（可为空）
     * @param requestColumns 请求列清单（逗号分隔，可为空）
     * @return 生效的导出列（逗号分隔，可为空）
     */
    static String resolveExportColumns(List<String> planColumns, String requestColumns) {
        if (StringUtils.isNotEmpty(requestColumns)) {
            return requestColumns;
        }
        if (planColumns != null && !planColumns.isEmpty()) {
            return String.join(",", planColumns);
        }
        return null;
    }

    /**
     * 解析导出行数上限：平台配置上限（缺失/非正数取平台默认值）与方案上限、请求上限取小
     *
     * @param platformMaxRows 平台配置上限（可为空）
     * @param planMaxRows     方案导出行数上限（可为空）
     * @param requestMaxRows  请求行数上限（可为空）
     * @return 生效上限
     */
    static int resolveExportLimit(Integer platformMaxRows, Integer planMaxRows, Integer requestMaxRows) {
        int limit = platformMaxRows == null || platformMaxRows <= 0 ? HARD_MAX_ROWS : platformMaxRows;
        if (planMaxRows != null && planMaxRows > 0) {
            limit = Math.min(limit, planMaxRows);
        }
        if (requestMaxRows != null && requestMaxRows > 0) {
            limit = Math.min(limit, requestMaxRows);
        }
        return limit;
    }

    /**
     * 单行是否满足平台注入条件（全部条件同时满足才算命中）
     * <p>支持 eq/ne/like/gt/ge/lt/le/in/notIn/between/isNull/isNotNull；数值按 BigDecimal 比较，
     * 集合/数组字段按包含判定，like 忽略大小写包含；未纳入校验的算子（fset/jset）按不命中处理，
     * 宁可少展示也不放行不应展示的行。</p>
     *
     * @param row      数据行（键为模型字段键）
     * @param injected 平台注入条件
     * @return true=保留该行
     */
    static boolean matchesInjectedFilters(Map<String, Object> row, List<BizDataFilter> injected) {
        if (ListUtils.isEmpty(injected)) {
            return true;
        }
        if (row == null) {
            return false;
        }
        for (var filter : injected) {
            if (filter == null || filter.getField() == null) {
                continue;
            }
            if (!matchesOne(row.get(filter.getField()), filter)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 单个条件判定
     *
     * @param rawValue 行内字段值
     * @param filter   条件
     * @return true=命中
     */
    private static boolean matchesOne(Object rawValue, BizDataFilter filter) {
        var op = filter.getOp() == null ? BizDataFilterOp.eq : filter.getOp();
        var expected = filter.getValue();
        switch (op) {
            case isNull:
                return isEmptyValue(rawValue);
            case isNotNull:
                return !isEmptyValue(rawValue);
            case eq:
                return containsValue(rawValue, expected);
            case ne:
                return !containsValue(rawValue, expected);
            case like:
                return likeValue(rawValue, expected);
            case in:
                return inValues(rawValue, expected);
            case notIn:
                return !inValues(rawValue, expected);
            case between:
                return betweenValue(rawValue, filter);
            default:
                break;
        }
        var compared = compareValues(rawValue, expected);
        if (compared == null) {
            return false;
        }
        return switch (op) {
            case gt -> compared > 0;
            case ge -> compared >= 0;
            case lt -> compared < 0;
            case le -> compared <= 0;
            default -> false;
        };
    }

    /**
     * 空值判定（null 或空集合/空数组）
     *
     * @param value 字段值
     * @return true=空
     */
    private static boolean isEmptyValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        return value instanceof Object[] array && array.length == 0;
    }

    /**
     * 等值/包含判定：标量按等值，集合/数组按元素包含
     *
     * @param rawValue 行内字段值
     * @param expected 条件值
     * @return true=命中
     */
    private static boolean containsValue(Object rawValue, Object expected) {
        if (rawValue instanceof Collection<?> collection) {
            for (var item : collection) {
                if (scalarEquals(item, expected)) {
                    return true;
                }
            }
            return false;
        }
        if (rawValue instanceof Object[] array) {
            for (var item : array) {
                if (scalarEquals(item, expected)) {
                    return true;
                }
            }
            return false;
        }
        return scalarEquals(rawValue, expected);
    }

    /**
     * 标量等值：数值按 BigDecimal 比较，布尔按文本忽略大小写，其余按文本比较
     *
     * @param left  左值
     * @param right 右值
     * @return true=相等
     */
    private static boolean scalarEquals(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        var leftNumber = toBigDecimal(left);
        var rightNumber = toBigDecimal(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber) == 0;
        }
        if (left instanceof Boolean || right instanceof Boolean) {
            return String.valueOf(left).equalsIgnoreCase(String.valueOf(right));
        }
        return String.valueOf(left).equals(String.valueOf(right));
    }

    /**
     * 模糊匹配：忽略大小写包含（去掉条件值里的 % 通配符），集合/数组任一元素命中即可
     *
     * @param rawValue 行内字段值
     * @param expected 条件值
     * @return true=命中
     */
    private static boolean likeValue(Object rawValue, Object expected) {
        if (expected == null || rawValue == null) {
            return false;
        }
        var needle = String.valueOf(expected).replace("%", "").toLowerCase();
        if (rawValue instanceof Collection<?> collection) {
            for (var item : collection) {
                if (item != null && String.valueOf(item).toLowerCase().contains(needle)) {
                    return true;
                }
            }
            return false;
        }
        if (rawValue instanceof Object[] array) {
            return Arrays.stream(array).anyMatch(item -> item != null
                    && String.valueOf(item).toLowerCase().contains(needle));
        }
        return String.valueOf(rawValue).toLowerCase().contains(needle);
    }

    /**
     * 比较判定（gt/ge/lt/le）：不可比较（任一为空）视为不命中
     *
     * @param rawValue 行内字段值
     * @param expected 条件值
     * @return 比较结果；不可比较时返回 null
     */
    private static Integer compareValues(Object rawValue, Object expected) {
        if (rawValue == null || expected == null) {
            return null;
        }
        if (rawValue instanceof Collection<?> || rawValue instanceof Object[]) {
            return null;
        }
        var leftNumber = toBigDecimal(rawValue);
        var rightNumber = toBigDecimal(expected);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber);
        }
        if (rawValue instanceof Comparable<?> && rawValue.getClass().isInstance(expected)) {
            @SuppressWarnings("unchecked")
            var comparable = (Comparable<Object>) rawValue;
            return Integer.signum(comparable.compareTo(expected));
        }
        return Integer.signum(String.valueOf(rawValue).compareTo(String.valueOf(expected)));
    }

    /**
     * 区间判定（between 闭区间；value2 缺失时接受 value 为两元素集合）
     *
     * @param rawValue 行内字段值
     * @param filter   条件
     * @return true=命中
     */
    private static boolean betweenValue(Object rawValue, BizDataFilter filter) {
        var low = filter.getValue();
        var high = filter.getValue2();
        if (high == null && low instanceof Collection<?> collection && collection.size() >= 2) {
            var items = new ArrayList<>(collection);
            low = items.getFirst();
            high = items.get(1);
        }
        var lowCompare = compareValues(rawValue, low);
        var highCompare = compareValues(rawValue, high);
        return lowCompare != null && highCompare != null && lowCompare >= 0 && highCompare <= 0;
    }

    /**
     * 多值命中（in/notIn）：条件值可为集合、数组或逗号串；数组字段按包含判定
     *
     * @param rawValue 行内字段值
     * @param expected 条件值
     * @return true=命中
     */
    private static boolean inValues(Object rawValue, Object expected) {
        var candidates = toCandidates(expected);
        if (candidates.isEmpty()) {
            return false;
        }
        for (var candidate : candidates) {
            if (containsValue(rawValue, candidate)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 条件值归一为候选集合（集合/数组/逗号串/单值）
     *
     * @param expected 条件值
     * @return 候选值集合
     */
    private static List<Object> toCandidates(Object expected) {
        return switch (expected) {
            case null -> List.of();
            case Collection<?> collection -> new ArrayList<>(collection);
            case Object[] array -> Arrays.asList(array);
            case String text -> Arrays.stream(text.split(",")).map(String::trim).filter(item -> !item.isEmpty())
                    .map(item -> (Object) item).toList();
            default -> List.of(expected);
        };
    }

    /**
     * 数值转换（非数值返回 null）
     *
     * @param value 值
     * @return BigDecimal；不可解析时为 null
     */
    private static BigDecimal toBigDecimal(Object value) {
        switch (value) {
            case null -> {
                return null;
            }
            case Boolean _ -> {
                return null;
            }
            case BigDecimal decimal -> {
                return decimal;
            }
            case Number number -> {
                return new BigDecimal(number.toString());
            }
            case String text -> {
                var trimmed = text.trim();
                if (trimmed.isEmpty()) {
                    return null;
                }
                try {
                    return new BigDecimal(trimmed);
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            default -> {
            }
        }
        return null;
    }

    /**
     * 按唯一标识批量取数（R3：引用回填、单据号展示、待办标题）
     * <p>模型方式按 500 分片 in 查询；脚本方式一次传入全批标识（强制批量而非循环），
     * 脚本返回行缺唯一标识直接拒绝。</p>
     *
     * @param modelId 数据模型ID
     * @param planId  按标识查询方案ID（为空=模型直查）
     * @param ids     唯一标识集合
     * @return 数据ID → 数据行（缺失标识缺键）
     */
    @Override
    public Map<Long, Map<String, Object>> byIds(Long modelId, Long planId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        var trace = new RunTrace(modelId, SCENE_BY_IDS);
        long start = System.nanoTime();
        try {
            var result = doByIds(modelId, planId, ids, trace);
            writeRunLog(trace, start, result.size(), TOTAL_EXACT, true, null);
            return result;
        } catch (RuntimeException e) {
            writeRunLog(trace, start, 0, null, false, errorSummary(e));
            throw e;
        }
    }

    /**
     * 按标识批量取数主流程
     *
     * @param modelId 数据模型ID
     * @param planId  按标识查询方案ID（为空=模型直查）
     * @param ids     唯一标识集合
     * @param trace   运行轨迹
     * @return 数据ID → 数据行
     */
    private Map<Long, Map<String, Object>> doByIds(Long modelId, Long planId, List<Long> ids, RunTrace trace) {
        var distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        AssertUtils.isTrue(distinctIds.size() <= HARD_MAX_ROWS,
                "单次按标识取数不能超过" + HARD_MAX_ROWS + "条");

        BizQueryPlanDTO plan = null;
        if (planId != null) {
            plan = resolvePlan(planId, modelId);
            trace.plan = plan;
            trace.mode = plan.getMode();
            AssertUtils.isTrue(SCENE_BY_IDS.equals(plan.getScene()),
                    "查询方案[" + plan.getName() + "]的读场景不适用于按标识批量取数");
        }
        if (plan == null || MODE_MODEL.equals(plan.getMode())) {
            var rows = readModelByIds(modelId, distinctIds);
            bizDataService.applyRowPipeline(modelId, rows);
            return toIdMap(rows);
        }
        if (MODE_SCRIPT.equals(plan.getMode())) {
            var script = requireScript(plan);
            var result = queryScriptExecutor.executeByIds(plan, script, distinctIds);
            trace.scriptId = script.getId();
            trace.scriptVersion = result.getScriptVersion();
            bizDataService.applyRowPipeline(modelId, result.getRows());
            return toIdMap(result.getRows());
        }
        throw new BusinessException(ERR_QUERY_DENIED,
                "查询方案[" + plan.getName() + "]的取数方式[" + plan.getMode() + "]尚未启用");
    }

    /**
     * 选择器查询（R4）：关键字远程搜索 + 分页，关键字为空直接返回空集合
     *
     * @param query 选择器请求（方案ID/关键字/页码/每页行数）
     * @return 选项分页结果（label/value 选项行）
     */
    @Override
    public BizLookupResult lookup(@Validated @NotNull(message = "查询参数不能为空") BizDataLookupQuery query) {
        var trace = new RunTrace(query.getModelId(), SCENE_LOOKUP);
        long start = System.nanoTime();
        try {
            var result = doLookup(query, trace);
            int rowCount = result.getData() == null ? 0 : result.getData().size();
            writeRunLog(trace, start, rowCount, result.getTotalMode(), true, null);
            return result;
        } catch (RuntimeException e) {
            writeRunLog(trace, start, 0, null, false, errorSummary(e));
            throw e;
        }
    }

    /**
     * 选择器取数主流程：解析方案形状后按加载方式分流
     *
     * @param query 选择器请求
     * @param trace 运行轨迹
     * @return 选项结果
     */
    private BizLookupResult doLookup(BizDataLookupQuery query, RunTrace trace) {
        var plan = resolvePlan(query.getPlanId(), query.getModelId());
        trace.plan = plan;
        trace.mode = plan.getMode();
        AssertUtils.isTrue(SCENE_LOOKUP.equals(plan.getScene()),
                "查询方案[" + plan.getName() + "]的读场景不适用于选择器");
        var format = BizQueryOptionShape.formatOf(plan.getOptionFormat());
        var loadMode = BizQueryOptionShape.loadModeOf(plan.getOptionLoadMode());
        var capabilities = plan.getCapabilities() == null ? List.<String>of() : plan.getCapabilities();
        var keywordEnabled = capabilities.contains(CAP_KEYWORD);
        //选择器请求可能不带模型ID（方案已绑定模型），读时计算字段校验取方案归属模型
        assertNoReadTimeFields(plan.getModelId(), "关键字搜索", plan.getKeywordFields());
        var keyword = query.getKeyword() == null ? "" : query.getKeyword().trim();
        query.setKeyword(keyword);
        if (MODE_SCRIPT.equals(plan.getMode())) {
            var script = requireScript(plan);
            var result = queryScriptExecutor.executeLookup(plan, script, query, format, loadMode);
            trace.scriptId = script.getId();
            trace.scriptVersion = result.getScriptVersion();
            return new BizLookupResult(result, capabilities, format, loadMode, keywordEnabled);
        }
        if (!MODE_MODEL.equals(plan.getMode())) {
            throw new BusinessException(ERR_QUERY_DENIED,
                    "查询方案[" + plan.getName() + "]的取数方式[" + plan.getMode() + "]尚未启用");
        }
        if (LOAD_MODE_FULL.equals(loadMode)) {
            return lookupFull(plan, format, capabilities, keywordEnabled);
        }
        if (LOAD_MODE_LAZY.equals(loadMode)) {
            return lookupLazy(plan, query, keyword, format, capabilities, keywordEnabled);
        }
        return lookupPaged(plan, query, keyword, format, capabilities, keywordEnabled);
    }

    /**
     * 关键字分页取数（平面+分页，存量口径）：空关键字不查询，避免选择器被当作全量列表通道
     *
     * @param plan           查询方案
     * @param query          选择器请求
     * @param keyword        已归一的关键字
     * @param format         选项数据格式
     * @param capabilities   方案能力声明
     * @param keywordEnabled 是否声明关键字搜索能力
     * @return 选项结果（当前页）
     */
    private BizLookupResult lookupPaged(BizQueryPlanDTO plan, BizDataLookupQuery query, String keyword, String format,
                                        List<String> capabilities, boolean keywordEnabled) {
        if (keyword.isEmpty()) {
            return new BizLookupResult(0L, List.of(), TOTAL_EXACT, List.of(), capabilities, format,
                    LOAD_MODE_PAGED, keywordEnabled);
        }
        int pageNum = query.getPageNum() == null || query.getPageNum() < 1 ? 1 : query.getPageNum();
        int pageSize = query.getPageSize() == null || query.getPageSize() < 1 ? 20
                : Math.min(query.getPageSize(), LOOKUP_MAX_PAGE_SIZE);
        var keywordFields = plan.getKeywordFields();
        AssertUtils.isTrue(ListUtils.isNotEmpty(keywordFields),
                "选择器方案[" + plan.getName() + "]未配置关键字搜索字段");
        var labelField = requireLabelField(plan);
        var valueField = valueFieldOf(plan);
        var rows = bizDataService.keywordRows(plan.getModelId(), keywordFields, keyword,
                (pageNum - 1) * pageSize, pageSize);
        bizDataService.applyRowPipeline(plan.getModelId(), rows);
        var items = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            items.add(optionItem(textOf(row.get(labelField)), row.get(valueField), null));
        }
        long total = bizDataService.keywordCount(plan.getModelId(), keywordFields, keyword);
        return new BizLookupResult(total, items, TOTAL_EXACT, List.of(), capabilities, format,
                LOAD_MODE_PAGED, keywordEnabled);
    }

    /**
     * 一次全量取数（平面或层级）：关键字仅由组件本地过滤，服务端只做范围与排序；超上限直接报错不截断
     *
     * @param plan           查询方案
     * @param format         选项数据格式
     * @param capabilities   方案能力声明
     * @param keywordEnabled 是否声明关键字搜索能力
     * @return 选项结果（平面为选项行，层级为根节点）
     */
    private BizLookupResult lookupFull(BizQueryPlanDTO plan, String format, List<String> capabilities,
                                       boolean keywordEnabled) {
        var labelField = requireLabelField(plan);
        var valueField = valueFieldOf(plan);
        var tree = OPTION_FORMAT_TREE.equals(format);
        var parentField = tree ? requireParentField(plan) : null;
        var rows = bizDataService.readRows(plan.getModelId(), List.of(), lookupOrders(plan.getModelId()), 0,
                LOOKUP_FULL_MAX_ROWS + 1);
        assertLookupRows(plan, rows);
        bizDataService.applyRowPipeline(plan.getModelId(), rows);
        var items = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            items.add(optionItem(textOf(row.get(labelField)), row.get(valueField),
                    parentField == null ? null : row.get(parentField)));
        }
        if (!tree) {
            return new BizLookupResult(items.size(), items, TOTAL_EXACT, List.of(), capabilities, format,
                    LOAD_MODE_FULL, keywordEnabled);
        }
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(items, warnings);
        return new BizLookupResult(roots.size(), roots, TOTAL_EXACT, warnings, capabilities, format,
                LOAD_MODE_FULL, keywordEnabled);
    }

    /**
     * 逐级取数（层级）：无关键字时按父级取一层；有关键字时跨层命中并补齐祖先链
     *
     * @param plan           查询方案
     * @param query          选择器请求
     * @param keyword        已归一的关键字
     * @param format         选项数据格式
     * @param capabilities   方案能力声明
     * @param keywordEnabled 是否声明关键字搜索能力
     * @return 选项结果（当前层或关键字裁剪树）
     */
    private BizLookupResult lookupLazy(BizQueryPlanDTO plan, BizDataLookupQuery query, String keyword, String format,
                                       List<String> capabilities, boolean keywordEnabled) {
        var labelField = requireLabelField(plan);
        var valueField = valueFieldOf(plan);
        var parentField = requireParentField(plan);
        var warnings = new ArrayList<String>();
        List<Map<String, Object>> rows;
        if (keyword.isEmpty()) {
            //空父级取根层，一次只取一层
            rows = bizDataService.readRows(plan.getModelId(),
                    List.of(parentFilter(parentField, query.getParentValue())), lookupOrders(plan.getModelId()),
                    0, LOOKUP_FULL_MAX_ROWS + 1);
            assertLookupRows(plan, rows);
            bizDataService.applyRowPipeline(plan.getModelId(), rows);
        } else {
            //跨层搜索：先按关键字命中，再补齐祖先链建树（组件需要完整路径才能展开并回显选中值）
            var keywordFields = plan.getKeywordFields();
            AssertUtils.isTrue(ListUtils.isNotEmpty(keywordFields),
                    "选择器方案[" + plan.getName() + "]未配置关键字搜索字段");
            rows = bizDataService.keywordRows(plan.getModelId(), keywordFields, keyword, 0,
                    LOOKUP_FULL_MAX_ROWS + 1);
            assertLookupRows(plan, rows);
            rows = withAncestors(plan, parentField, valueField, rows, warnings);
        }
        var items = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            items.add(optionItem(textOf(row.get(labelField)), row.get(valueField), row.get(parentField)));
        }
        markHasChildren(plan.getModelId(), parentField, items);
        var roots = LookupTreeAssembler.build(items, warnings);
        return new BizLookupResult(roots.size(), roots, TOTAL_EXACT, warnings, capabilities, format,
                LOAD_MODE_LAZY, keywordEnabled);
    }

    /**
     * 逐级加载的层级过滤：父级为空取根层（父级列为空），否则按父级取值等值匹配
     *
     * @param parentField 父级字段键
     * @param parentValue 父级取值（空表示根层）
     * @return 筛选条件
     */
    private static BizDataFilter parentFilter(String parentField, String parentValue) {
        var filter = new BizDataFilter();
        filter.setField(parentField);
        var value = parentValue == null ? "" : parentValue.trim();
        if (value.isEmpty()) {
            filter.setOp(BizDataFilterOp.isNull);
        } else {
            filter.setOp(BizDataFilterOp.eq);
            filter.setValue(value);
        }
        return filter;
    }

    /**
     * 补齐祖先链：从命中行沿父级向上回溯，把祖先行一并带回（深度上限见 {@code LOOKUP_ANCESTOR_MAX_DEPTH}）
     * <p>父级不在本模型结果集内的节点（外部父级、数据缺失）停止上溯；
     * 返回行顺序为命中行在前、祖先后后，建树时保持该顺序。</p>
     *
     * @param plan        查询方案
     * @param parentField 父级字段键
     * @param valueField  取值字段键
     * @param hits        关键字命中行
     * @param warnings    告警收集器
     * @return 命中行与祖先行（已跑后处理管线）
     */
    private List<Map<String, Object>> withAncestors(BizQueryPlanDTO plan, String parentField, String valueField,
                                                    List<Map<String, Object>> hits, List<String> warnings) {
        var modelId = plan.getModelId();
        var collected = new LinkedHashMap<String, Map<String, Object>>(Math.max(4, hits.size() * 2));
        for (var row : hits) {
            var key = keyOfValue(row.get(valueField));
            if (key != null) {
                collected.putIfAbsent(key, row);
            }
        }
        var queried = new HashSet<String>();
        var frontier = parentsOf(collected.values(), parentField, collected.keySet(), queried);
        int depth = 0;
        while (!frontier.isEmpty()) {
            if (depth >= LOOKUP_ANCESTOR_MAX_DEPTH) {
                warnings.add("祖先链超过" + LOOKUP_ANCESTOR_MAX_DEPTH + "层，已停止向上补齐");
                break;
            }
            depth++;
            var layer = new ArrayList<Map<String, Object>>();
            for (var chunk : ListUtils.splitList(new ArrayList<>(frontier), IDS_CHUNK)) {
                var filter = new BizDataFilter();
                filter.setField(valueField);
                filter.setOp(BizDataFilterOp.in);
                filter.setValue(chunk);
                for (var row : bizDataService.readRows(modelId, List.of(filter), null, 0, LOOKUP_FULL_MAX_ROWS)) {
                    var key = keyOfValue(row.get(valueField));
                    if (key != null && !collected.containsKey(key)) {
                        collected.put(key, row);
                        layer.add(row);
                    }
                }
            }
            frontier = parentsOf(layer, parentField, collected.keySet(), queried);
        }
        var rows = new ArrayList<>(collected.values());
        bizDataService.applyRowPipeline(modelId, rows);
        return rows;
    }

    /**
     * 收集一批行的父级取值（排除空值、已收集的取值与已查询过的取值）
     *
     * @param rows        数据行
     * @param parentField 父级字段键
     * @param knownValues 已收集的取值（不再上溯）
     * @param queried     已查询过的父级取值（跨层去重）
     * @return 待上溯的父级取值
     */
    private static Set<String> parentsOf(Collection<Map<String, Object>> rows, String parentField,
                                         Set<String> knownValues, Set<String> queried) {
        var parents = new LinkedHashSet<String>();
        for (var row : rows) {
            var parentKey = keyOfValue(row.get(parentField));
            if (parentKey != null && !knownValues.contains(parentKey) && queried.add(parentKey)) {
                parents.add(parentKey);
            }
        }
        return parents;
    }

    /**
     * 逐级加载的子层判定：把本层取值批量交给库内去重查询，标记哪些节点还有下一层
     *
     * @param modelId     数据模型ID
     * @param parentField 父级字段键
     * @param items       本层选项行（原地写入 hasChildren）
     */
    private void markHasChildren(Long modelId, String parentField, List<Map<String, Object>> items) {
        if (items.isEmpty()) {
            return;
        }
        var values = items.stream().map(item -> item.get(LookupTreeAssembler.VALUE))
                .filter(Objects::nonNull).toList();
        if (values.isEmpty()) {
            return;
        }
        var parents = bizDataService.existingParentValues(modelId, parentField, values);
        for (var item : items) {
            var value = item.get(LookupTreeAssembler.VALUE);
            item.put("hasChildren", value != null && parents.contains(String.valueOf(value)));
        }
    }

    /**
     * 构造选项行（显示文本/取值，层级选项附父级取值）
     *
     * @param label       显示文本
     * @param value       取值
     * @param parentValue 父级取值（空值不写键，建树时按根处理）
     * @return 选项行
     */
    private static Map<String, Object> optionItem(String label, Object value, Object parentValue) {
        var item = new LinkedHashMap<String, Object>(parentValue == null ? 2 : 3);
        item.put(LookupTreeAssembler.LABEL, label);
        item.put(LookupTreeAssembler.VALUE, value);
        if (parentValue != null) {
            item.put(LookupTreeAssembler.PARENT_VALUE, parentValue);
        }
        return item;
    }

    /**
     * 选项取数排序：模型有内置排序列时优先按排序号，再按 ID 保证顺序稳定
     *
     * @param modelId 数据模型ID
     * @return 排序条件
     */
    private List<BizDataOrder> lookupOrders(Long modelId) {
        var meta = metaService.getMeta(modelId);
        var orders = new ArrayList<BizDataOrder>(2);
        if (meta != null && meta.getFields() != null
                && meta.getFields().stream().anyMatch(field -> SORT_COLUMN.equals(field.getFieldKey()))) {
            orders.add(orderOf(SORT_COLUMN));
        }
        orders.add(orderOf(Entity.Fields.id));
        return orders;
    }

    /**
     * 构造升序排序条件
     *
     * @param field 排序字段键
     * @return 排序条件
     */
    private static BizDataOrder orderOf(String field) {
        var order = new BizDataOrder();
        order.setField(field);
        return order;
    }

    /**
     * 选择器方案的显示字段（必填）
     *
     * @param plan 查询方案
     * @return 显示字段键
     */
    private static String requireLabelField(BizQueryPlanDTO plan) {
        AssertUtils.notEmpty(plan.getLabelField(), "选择器方案[" + plan.getName() + "]未配置显示字段");
        return plan.getLabelField();
    }

    /**
     * 选择器层级方案的父级字段（必填）
     *
     * @param plan 查询方案
     * @return 父级字段键
     */
    private static String requireParentField(BizQueryPlanDTO plan) {
        AssertUtils.notEmpty(plan.getOptionParentField(), "查询方案[" + plan.getName() + "]未配置父级字段");
        return plan.getOptionParentField();
    }

    /**
     * 选项取值字段：未声明时按主键
     *
     * @param plan 查询方案
     * @return 取值字段键
     */
    private static String valueFieldOf(BizQueryPlanDTO plan) {
        return StringUtils.isEmpty(plan.getOptionValueField()) ? Entity.Fields.id : plan.getOptionValueField();
    }

    /**
     * 选项行数触顶校验：超出上限直接报错，不截断、不降级
     *
     * @param plan 查询方案
     * @param rows 取数结果
     */
    private void assertLookupRows(BizQueryPlanDTO plan, List<Map<String, Object>> rows) {
        if (rows.size() > LOOKUP_FULL_MAX_ROWS) {
            throw new BusinessException(ERR_MEMORY_OVERFLOW,
                    "查询方案[" + plan.getName() + "]选项超过上限[" + LOOKUP_FULL_MAX_ROWS
                            + "]行，请缩小数据范围或改用分页加载方式");
        }
    }

    /**
     * 选项取值安全转比较键（空值返回 null）
     *
     * @param value 列值
     * @return 比较键
     */
    private static String keyOfValue(Object value) {
        if (value == null) {
            return null;
        }
        var text = String.valueOf(value);
        return text.isEmpty() ? null : text;
    }

    /**
     * 聚合统计（R6）：模型方式按库内计数，脚本方式执行聚合脚本；不支持钩子方式
     *
     * @param query 聚合请求
     * @return 聚合结果（只读指标）
     */
    @Override
    public BizAggregateResult aggregate(@Validated @NotNull(message = "查询参数不能为空") BizDataAggregateQuery query) {
        var trace = new RunTrace(query.getModelId(), SCENE_AGGREGATE);
        long start = System.nanoTime();
        try {
            var result = doAggregate(query, trace);
            int rowCount = result.getValues() == null ? 0 : result.getValues().size();
            writeRunLog(trace, start, rowCount, result.getTotalMode(), true, null);
            return result;
        } catch (RuntimeException e) {
            writeRunLog(trace, start, 0, null, false, errorSummary(e));
            throw e;
        }
    }

    /**
     * 聚合统计主流程
     *
     * @param query 聚合请求
     * @param trace 运行轨迹
     * @return 聚合结果
     */
    private BizAggregateResult doAggregate(BizDataAggregateQuery query, RunTrace trace) {
        //聚合指标与分组字段同样不能是读时计算字段（不落库、无可信值）
        assertNoReadTimeFields(query.getModelId(), "聚合统计", filterOrderFields(query.getFilters(), null));
        BizQueryPlanDTO plan = null;
        if (query.getPlanId() != null) {
            plan = resolvePlan(query.getPlanId(), query.getModelId());
            trace.plan = plan;
            trace.mode = plan.getMode();
            AssertUtils.isTrue(SCENE_AGGREGATE.equals(plan.getScene()),
                    "查询方案[" + plan.getName() + "]的读场景不适用于聚合统计");
        }
        if (plan == null || MODE_MODEL.equals(plan.getMode())) {
            long start = System.nanoTime();
            var values = new LinkedHashMap<String, Object>(1);
            values.put("count", bizDataService.countRows(query.getModelId(), query.getFilters()));
            var result = new BizAggregateResult();
            result.setValues(values);
            result.setTotalMode(TOTAL_EXACT);
            result.setWarnings(new ArrayList<>());
            result.setCostMs((System.nanoTime() - start) / 1_000_000);
            result.setMode(MODE_MODEL);
            return result;
        }
        if (MODE_SCRIPT.equals(plan.getMode())) {
            var script = requireScript(plan);
            var result = queryScriptExecutor.executeAggregate(plan, script, query);
            trace.scriptId = script.getId();
            trace.scriptVersion = result.getScriptVersion();
            return result;
        }
        if (MODE_HOOK.equals(plan.getMode())) {
            throw new BusinessException(ERR_QUERY_DENIED, "聚合场景不支持钩子方式");
        }
        throw new BusinessException(ERR_QUERY_DENIED,
                "查询方案[" + plan.getName() + "]的取数方式[" + plan.getMode() + "]尚未启用");
    }

    /**
     * 业务数据导出到文件（R7）：解析方案与上限 → 游标/脚本取数 → 逐批后处理并写入临时 xlsx → 移交文件服务。
     * <p>全局互斥由导出任务服务在创建任务时持锁 + 运行标记保证，本方法自身不持锁，
     * 以便在异步线程中执行（异步线程不是锁持有线程，不能再抢同一把锁）。</p>
     * <p>进度回调每批触发一次，供任务记录刷新已处理行数；传 null 表示不汇报。</p>
     *
     * @param query    导出请求
     * @param progress 已处理行数回调
     * @return 导出文件句柄
     */
    @Override
    public BizExportFile exportToFile(@Validated @NotNull(message = "导出参数不能为空") BizDataExportQuery query,
                                      IntConsumer progress) {
        var trace = new RunTrace(query.getModelId(), SCENE_EXPORT);
        long start = System.nanoTime();
        try {
            var outcome = doExportToFile(query, trace, progress);
            writeRunLog(trace, start, outcome.rowCount(), TOTAL_EXACT, true, null);
            return outcome.file();
        } catch (RuntimeException e) {
            writeRunLog(trace, start, 0, null, false, errorSummary(e));
            throw e;
        }
    }

    /**
     * 平台导出行数硬上限（系统配置 {@code open-loom.biz.export.max-rows}，缺失或非正数时取平台默认值）
     *
     * @return 导出上限
     */
    @Override
    public int exportLimit() {
        return resolveExportLimit(configService.getInteger(ConfigKey.BIZ_EXPORT_MAX_ROWS), null, null);
    }

    /**
     * 运行态导出方案选项集：平台上限与请求清单内的导出方案摘要。
     * <p>失效方案（删除、改场景、模型不匹配）由方案服务静默过滤，返回空清单时由前端提示重新绑定。</p>
     *
     * @param query 模型与导出方案ID清单
     * @return 平台上限与命中方案摘要
     */
    @Override
    public BizExportPlanOptions exportPlanOptions(@Validated @NotNull(message = "导出方案查询不能为空") BizDataExportPlanQuery query) {
        var result = new BizExportPlanOptions();
        result.setMaxRows(exportLimit());
        result.setPlans(bizQueryPlanService.getExportPlanOptions(query.getModelId(), query.getPlanIds()));
        return result;
    }

    /**
     * 导出主流程：解析方案与限制 → 解析表头 → 逐批取数并写入临时文件 → 移交文件服务
     *
     * @param query    导出请求
     * @param trace    运行轨迹
     * @param progress 已处理行数回调（可为 null）
     * @return 导出结果（文件句柄与实际导出行数）
     */
    private ExportOutcome doExportToFile(BizDataExportQuery query, RunTrace trace, IntConsumer progress) {
        BizQueryPlanDTO plan = null;
        if (query.getPlanId() != null) {
            plan = resolvePlan(query.getPlanId(), query.getModelId());
            trace.plan = plan;
            trace.mode = plan.getMode();
            AssertUtils.isTrue(SCENE_EXPORT.equals(plan.getScene()),
                    "查询方案[" + plan.getName() + "]的读场景不适用于导出");
            //能力声明为 null 表示未声明（不限制），声明了但不含导出则整体拒绝（与前端 planAllows 同口径）
            denyIf(!exportAllowed(plan.getCapabilities()),
                    "查询方案[" + plan.getName() + "]未声明导出能力");
        }
        //行数上限取平台配置、方案独立上限与请求上限的较小值
        int limit = resolveExportLimit(configService.getInteger(ConfigKey.BIZ_EXPORT_MAX_ROWS),
                plan == null ? null : plan.getExportMaxRows(), query.getMaxRows());
        List<BizDataFilter> filters = parseJsonList(query.getFilters(),
                new TypeReference<List<BizDataFilter>>() {
                }.getType(), "筛选条件");
        List<BizDataFilter> injectedFilters = parseJsonList(query.getInjectedFilters(),
                new TypeReference<List<BizDataFilter>>() {
                }.getType(), "平台注入条件");
        List<BizDataOrder> orders = parseJsonList(query.getOrders(),
                new TypeReference<List<BizDataOrder>>() {
                }.getType(), "排序条件");
        Map<String, Object> params = parseJsonParams(query.getParams());
        //导出方案声明的参数默认值在缺失时兜底：前端只透传列表侧参数值，同名键仍以请求为准
        applyExportParamDefaults(plan, params);
        //导出列以请求为准（导出设置弹窗的勾选只对本次生效），未传时回退方案导出列，最终回退模型全部可导出字段
        String columns = resolveExportColumns(plan == null ? null : plan.getExportColumns(), query.getColumns());
        //导出列若显式包含读时计算字段直接拒绝（空列清单的默认表头在表头解析内剔除）
        assertNoReadTimeFields(query.getModelId(), "导出", splitColumns(columns));
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            params.putIfAbsent(KEYWORD_PARAM, query.getKeyword());
        }
        var head = resolveExportHead(query.getModelId(), columns);
        //导出列单元格类型来自方案标记，按实际表头列对齐（请求覆盖列后未落表的标记自动忽略）
        var cellTypes = resolveExportCellTypes(plan, head.keys());
        var renderer = new ExportCellRenderer(head.keys(), cellTypes, query.getModelId(),
                query.getBaseUrl(), fileService);

        var pageQuery = new BizDataPageQuery();
        pageQuery.setModelId(query.getModelId());
        pageQuery.setPlanId(query.getPlanId());
        //导出不分页：页码/每页行数仅作载体填充，流式取数忽略
        pageQuery.setPageNum(1);
        pageQuery.setPageSize(limit);
        pageQuery.setFilters(filters);
        pageQuery.setInjectedFilters(injectedFilters);
        pageQuery.setOrders(orders);
        pageQuery.setParams(params);

        var file = new File(System.getProperty("java.io.tmpdir"),
                EXPORT_TEMP_PREFIX + UUID.randomUUID().toString().replace("-", "") + ".xlsx");
        var fileName = head.fileName() + DateUtil.format(new Date(), DatePattern.PURE_DATETIME_PATTERN) + ".xlsx";
        int rowCount;
        try {
            var handler = new ExportMediaCellHandler(cellTypes, headHeaders(head));
            try (var workbook = new ExcelWorkbook(ExcelUtils.formatExcel(10, false))) {
                var sheet = workbook.createSheet("数据", headHeaders(head), List.of(handler), List.of(handler));
                var counter = new ExportRowCounter(limit, progress);
                rowCount = writeExportRows(pageQuery, plan, trace, renderer, injectedFilters, sheet, counter);
                try {
                    workbook.writeTo(file);
                } catch (IOException e) {
                    throw new UncheckedIOException("写出导出文件失败", e);
                }
            }
        } catch (RuntimeException e) {
            file.delete();
            throw e;
        }
        try {
            //工作簿在 close 时才释放临时文件，移交文件服务必须在此之后，否则可能存入空文件
            var fileId = fileService.save(file, fileName, null);
            return new ExportOutcome(new BizExportFile(fileId, fileName), rowCount);
        } finally {
            file.delete();
        }
    }

    /**
     * 按取数方式分批取数并写入工作簿（模型走游标、钩子走游标+逐批钩子、脚本由脚本一次返回后切批）
     *
     * @param query           导出条件
     * @param plan            导出方案（可为空，为空走模型直查）
     * @param trace           运行轨迹
     * @param renderer        单元格渲染器（含导出列键与列类型）
     * @param injectedFilters 平台注入条件
     * @param sheet           数据页
     * @param counter         行数计数器
     * @return 实际导出行数
     */
    private int writeExportRows(BizDataPageQuery query, BizQueryPlanDTO plan, RunTrace trace,
                                ExportCellRenderer renderer, List<BizDataFilter> injectedFilters,
                                ExcelSheet sheet, ExportRowCounter counter) {
        String mode = plan == null ? MODE_MODEL : plan.getMode();
        switch (mode) {
            case MODE_MODEL ->
                //模型直查把平台注入条件作为库内条件（同字段覆盖），游标按批回调，不把结果集载入内存
                    bizDataService.streamRows(mergeInjectedFilters(query), EXPORT_FETCH_SIZE, EXPORT_CHUNK_SIZE,
                            chunk -> writeExportBatch(chunk, renderer, query.getModelId(), injectedFilters, plan, null,
                                    sheet, counter));
            case MODE_HOOK -> writeHookExport(query, plan, trace, renderer, injectedFilters, sheet, counter);
            case MODE_SCRIPT -> writeScriptExport(query, plan, trace, renderer, sheet, counter);
            case null, default -> throw new BusinessException(ERR_QUERY_DENIED,
                    "查询方案[" + plan.getName() + "]的取数方式[" + mode + "]尚未启用");
        }
        return counter.rows();
    }

    /**
     * 钩子方式导出：查询前钩子执行一次加工条件，查询后钩子每批执行一次（入参只有 rows，不传 total）
     *
     * @param query           导出条件
     * @param plan            钩子方式的导出方案
     * @param trace           运行轨迹
     * @param renderer        单元格渲染器（含导出列键与列类型）
     * @param injectedFilters 平台注入条件
     * @param sheet           数据页
     * @param counter         行数计数器
     */
    private void writeHookExport(BizDataPageQuery query, BizQueryPlanDTO plan, RunTrace trace,
                                 ExportCellRenderer renderer, List<BizDataFilter> injectedFilters,
                                 ExcelSheet sheet, ExportRowCounter counter) {
        if (plan.getBeforeHookId() == null && plan.getAfterHookId() == null) {
            throw new BusinessException(ERR_QUERY_DENIED, "钩子方式至少要配置一个钩子脚本");
        }
        var effective = query;
        if (plan.getBeforeHookId() != null) {
            var beforeHook = bizQueryScriptService.getPublished(plan.getBeforeHookId());
            trace.scriptId = beforeHook.getId();
            trace.scriptVersion = beforeHook.getCurrentVersion();
            var hookResult = queryScriptExecutor.executeHook(plan, beforeHook, beforeHookInput(query, false));
            effective = hookOverrides(query, hookResult);
            assertHookFields(query.getModelId(), hookResult, effective);
        }
        final BizQueryScriptDTO afterHook = plan.getAfterHookId() == null ? null
                : bizQueryScriptService.getPublished(plan.getAfterHookId());
        if (afterHook != null) {
            trace.scriptId = afterHook.getId();
            trace.scriptVersion = afterHook.getCurrentVersion();
        }
        var streamQuery = mergeInjectedFilters(effective);
        bizDataService.streamRows(streamQuery, EXPORT_FETCH_SIZE, EXPORT_CHUNK_SIZE,
                chunk -> writeExportBatch(chunk, renderer, query.getModelId(), injectedFilters, plan, afterHook,
                        sheet, counter));
    }

    /**
     * 脚本方式导出：脚本不分页、一次返回最终数据行，平台按批走后处理管线并写入工作簿
     * <p>筛选条件下发给脚本由脚本自行消费；返回后平台仍按原始注入条件二次校验，
     * 防止脚本忽略条件越权导出。</p>
     *
     * @param query    导出条件
     * @param plan     脚本方式的导出方案
     * @param trace    运行轨迹
     * @param renderer 单元格渲染器（含导出列键与列类型）
     * @param sheet    数据页
     * @param counter  行数计数器
     */
    private void writeScriptExport(BizDataPageQuery query, BizQueryPlanDTO plan, RunTrace trace,
                                   ExportCellRenderer renderer, ExcelSheet sheet,
                                   ExportRowCounter counter) {
        var script = requireScript(plan);
        //脚本不分页：把本次导出的行数上限下发给执行器，超限时在投影前截断（不再全量载入后由计数器兜底）
        var scriptResult = queryScriptExecutor.executeExport(plan, script, mergeInjectedFilters(query),
                counter.limit());
        trace.scriptId = script.getId();
        trace.scriptVersion = scriptResult.getScriptVersion();
        for (var warning : scriptResult.getWarnings()) {
            log.warn("业务导出脚本[{}]：{}", script.getName(), warning);
        }
        for (var chunk : ListUtils.splitList(scriptResult.getRows(), EXPORT_CHUNK_SIZE)) {
            writeExportBatch(new ArrayList<>(chunk), renderer, query.getModelId(), query.getInjectedFilters(), plan, null,
                    sheet, counter);
        }
    }

    /**
     * 写入一批数据：后处理管线 → 引用回填 → 查询后钩子（钩子方式）→ 平台注入条件校验 → 按导出列转行写入
     * <p>累计行数超过上限时立即失败（不截断）：已写入的临时文件整体作废。</p>
     *
     * @param batch           数据行批次
     * @param renderer        单元格渲染器（含导出列键与列类型）
     * @param modelId         数据模型ID
     * @param injectedFilters 平台注入条件
     * @param plan            导出方案（模型直查时为空）
     * @param afterHook       查询后钩子（仅钩子方式非空）
     * @param sheet           数据页
     * @param counter         行数计数器
     */
    private void writeExportBatch(List<Map<String, Object>> batch, ExportCellRenderer renderer, Long modelId,
                                  List<BizDataFilter> injectedFilters, BizQueryPlanDTO plan,
                                  BizQueryScriptDTO afterHook, ExcelSheet sheet,
                                  ExportRowCounter counter) {
        if (ListUtils.isEmpty(batch)) {
            return;
        }
        bizDataService.applyRowPipeline(modelId, batch);
        applyPlanRefBackfill(modelId, batch);
        var rows = afterHook == null ? batch : afterHookRows(plan, afterHook, modelId, batch, null);
        var filtered = filterInjectedRows(rows, injectedFilters, List.of(), TOTAL_EXACT);
        if (filtered.rows().size() < rows.size()) {
            log.warn("业务导出[{}]按平台注入条件过滤掉{}行", modelId, rows.size() - filtered.rows().size());
        }
        var lines = new ArrayList<List<Object>>(filtered.rows().size());
        for (var row : filtered.rows()) {
            lines.add(renderer.line(row));
        }
        counter.add(lines.size());
        sheet.write(lines);
    }

    /**
     * 解析导出表头：表头取模型字段显示名，导出列为空时导出全部可导出字段
     * <p>显式导出列支持引用属性合成键（{@code 引用字段fieldKey$目标字段fieldKey}）：
     * 合成键由导出批次的后处理管线（fillObjectRefs）回填，表头显示为「引用字段名/目标字段名」。
     * 默认列（未显式指定）不展开引用属性，避免列数爆炸。</p>
     *
     * @param modelId 数据模型ID
     * @param columns 导出字段键（逗号分隔，为空导出全部可见字段）
     * @return 表头（列键、表头结构与文件名主干）
     */
    private ExportHead resolveExportHead(Long modelId, String columns) {
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var fieldByKey = new LinkedHashMap<String, SysBizDataModelFieldEntity>();
        for (var field : meta.getFields()) {
            fieldByKey.put(field.getFieldKey(), field);
        }
        var keys = new ArrayList<String>();
        var headers = new ArrayList<String>();
        var requested = splitColumns(columns);
        if (requested.isEmpty()) {
            for (var field : meta.getFields()) {
                var key = field.getFieldKey();
                //读时计算字段不落库、不可导出（显式列清单在导出主流程已直接拒绝）
                if (Boolean.TRUE.equals(field.getHidden()) || READ_HIDDEN_COLUMNS.contains(key)
                        || Entity.Fields.id.equals(key) || isReadTimeField(field)) {
                    continue;
                }
                keys.add(key);
                headers.add(fieldDisplayName(field));
            }
        } else {
            for (var column : requested) {
                var field = fieldByKey.get(column);
                if (field != null) {
                    //显式列也必须落在模型字段内且非隐藏列，避免越过列表可见性导出敏感列
                    if (Boolean.TRUE.equals(field.getHidden())
                            || READ_HIDDEN_COLUMNS.contains(field.getFieldKey())) {
                        continue;
                    }
                    keys.add(column);
                    headers.add(fieldDisplayName(field));
                    continue;
                }
                //引用属性合成键：目标模型字段已由 fillObjectRefs 回填到行内
                var refHeader = resolveRefAttrHeader(fieldByKey, column);
                if (refHeader != null) {
                    keys.add(column);
                    headers.add(refHeader);
                }
            }
            AssertUtils.isFalse(keys.isEmpty(), "导出列均不在可导出的模型字段中");
        }
        AssertUtils.isFalse(headers.isEmpty(), "模型未配置可导出的字段");
        var fileName = StringUtils.isEmpty(meta.getModel().getName())
                ? meta.getModel().getCode() : meta.getModel().getName();
        return new ExportHead(keys, buildExportHeadList(headers), fileName);
    }

    /**
     * 解析引用属性合成键的表头名：拆键后两级校验，与后处理管线 fillObjectRefs 的展开口径一致
     * <p>一级须为本模型的 OBJECT(other_module) 引用字段且未隐藏、非内部列；
     * 二级须存在于被引用模型、是普通（非 OBJECT）可见字段。任一层不满足返回 null（调用方按不可导出跳过）。</p>
     *
     * @param fieldByKey 本模型字段（字段键 → 字段定义）
     * @param column     导出列键
     * @return 表头名「引用字段名/目标字段名」；非合成键或不合法时返回 null
     */
    private String resolveRefAttrHeader(Map<String, SysBizDataModelFieldEntity> fieldByKey, String column) {
        var split = splitRefAttrKey(column);
        if (split == null) {
            return null;
        }
        var refField = fieldByKey.get(split[0]);
        if (!isRefAttrSource(refField)) {
            return null;
        }
        var refMeta = metaService.getMeta(refField.getRefModelId());
        return refMeta == null ? null : refAttrHeaderOf(refField, split[1], refMeta.getFields());
    }

    /**
     * 拆分引用属性合成键（引用字段fieldKey$目标字段fieldKey）
     *
     * @param column 导出列键
     * @return 长度为 2 的数组（引用字段键、目标字段键）；非合成键返回 null
     */
    static String[] splitRefAttrKey(String column) {
        if (StringUtils.isEmpty(column)) {
            return null;
        }
        int separator = column.indexOf(BizDesignFieldConstants.REF_ATTR_SEPARATOR);
        if (separator <= 0 || separator >= column.length() - 1) {
            return null;
        }
        return new String[]{column.substring(0, separator), column.substring(separator + 1)};
    }

    /**
     * 一级字段是否可作为引用属性来源：本模型的 OBJECT(other_module) 引用字段、已配置被引用模型、未隐藏、非内部列
     *
     * @param refField 一级字段
     * @return true=可展开
     */
    static boolean isRefAttrSource(SysBizDataModelFieldEntity refField) {
        return refField != null
                && BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(refField.getType())
                && BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE.equals(refField.getObjectSource())
                && refField.getRefModelId() != null
                && !Boolean.TRUE.equals(refField.getHidden())
                && !READ_HIDDEN_COLUMNS.contains(refField.getFieldKey());
    }

    /**
     * 引用属性合成键的表头名（二级校验：目标字段存在、非 OBJECT、未隐藏、非读时计算）
     * <p>与后处理管线 fillObjectRefs 的展开口径一致：只展开一层，被引用模型的 OBJECT 字段不回填。</p>
     *
     * @param refField   一级引用字段
     * @param attrKey    目标字段键
     * @param attrFields 被引用模型的字段列表
     * @return 表头名「引用字段名/目标字段名」；目标字段不合法或不存在返回 null
     */
    static String refAttrHeaderOf(SysBizDataModelFieldEntity refField, String attrKey,
                                  List<SysBizDataModelFieldEntity> attrFields) {
        for (var attr : attrFields) {
            if (!attrKey.equals(attr.getFieldKey())) {
                continue;
            }
            if (BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(attr.getType())
                    || Boolean.TRUE.equals(attr.getHidden()) || isReadTimeField(attr)) {
                return null;
            }
            return fieldDisplayName(refField) + "/" + fieldDisplayName(attr);
        }
        return null;
    }

    /**
     * 字段显示名（缺失时退回字段键）
     *
     * @param field 模型字段
     * @return 显示名
     */
    private static String fieldDisplayName(SysBizDataModelFieldEntity field) {
        return StringUtils.isEmpty(field.getName()) ? field.getFieldKey() : field.getName();
    }

    /**
     * 构造导出表头结构：外层元素是列、内层元素是该列的层级表头，导出统一为单级表头。
     * <p>包内可见供导出表头单测断言「每个字段恰好一列」，写反（一层包住全部列名）会退化成单列多行表头。</p>
     *
     * @param headers 列显示名（顺序与导出列一致）
     * @return 每个字段一列、单级表头的表头结构
     */
    static List<List<String>> buildExportHeadList(List<String> headers) {
        var headList = new ArrayList<List<String>>(headers.size());
        for (var header : headers) {
            headList.add(List.of(header));
        }
        return headList;
    }

    /**
     * 提取每列的表头标题（导出统一为单级表头，取首行），供列宽估算使用
     *
     * @param head 导出表头
     * @return 与导出列等长的标题列表
     */
    private static List<String> headHeaders(ExportHead head) {
        var headers = new ArrayList<String>(head.headList().size());
        for (var cell : head.headList()) {
            headers.add(cell.isEmpty() ? "" : cell.getFirst());
        }
        return headers;
    }

    /**
     * 解析 JSON 数组（空串返回空列表，格式非法报业务异常）
     *
     * @param json  JSON 文本
     * @param type  目标类型
     * @param label 用于提示的名称
     * @return 解析结果
     */
    private <E> List<E> parseJsonList(String json, java.lang.reflect.Type type, String label) {
        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        try {
            List<E> parsed = JsonUtils.deserialize(json, type);
            return parsed == null ? new ArrayList<>() : parsed;
        } catch (Exception e) {
            throw new BusinessException(label + "格式不合法，请检查后重试");
        }
    }

    /**
     * 解析 JSON 对象参数（空串返回空 Map，格式非法报业务异常）
     *
     * @param json JSON 文本
     * @return 参数表
     */
    private Map<String, Object> parseJsonParams(String json) {
        if (StringUtils.isEmpty(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = JsonUtils.deserialize(json, new TypeReference<Map<String, Object>>() {
            }.getType());
            return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
        } catch (Exception e) {
            throw new BusinessException("查询参数格式不合法，请检查后重试");
        }
    }

    /**
     * 补齐导出方案的参数默认值（请求已提供同名键时保留请求值）
     * <p>导出设置弹窗只透传列表侧参数值，导出方案另行声明的参数若无请求值，必须用声明默认值兜底，
     * 否则钩子/脚本会收到 null。类型转换与脚本执行侧共用 {@link QueryScriptExecutor#parseDefault}。</p>
     *
     * @param plan   导出方案（为空时不做处理）
     * @param params 请求参数表（原地补齐）
     */
    private static void applyExportParamDefaults(BizQueryPlanDTO plan, Map<String, Object> params) {
        if (plan == null || plan.getParams() == null) {
            return;
        }
        for (var def : plan.getParams()) {
            if (def.getName() == null || params.get(def.getName()) != null) {
                continue;
            }
            var defaultValue = QueryScriptExecutor.parseDefault(def);
            if (defaultValue != null) {
                params.put(def.getName(), defaultValue);
            }
        }
    }

    /**
     * 单元格取值：null 写空串，JDBC 原始类型归一到导出内核支持的类型，集合/数组用逗号拼接，其余原样
     * <p>流式取数直接产出 ResultSet 的原生对象（Timestamp/Clob 等），不经 easy-query 的值转换，
     * 而导出内核对这些类型没有内置转换器；不在此归一，整批导出会因单元格类型不受支持而中断。</p>
     *
     * @param value 字段值
     * @return 单元格值
     */
    static Object cellText(Object value) {
        switch (value) {
            case null -> {
                return "";
            }
            case Timestamp timestamp -> {
                return timestamp.toLocalDateTime();
            }
            case java.sql.Date date -> {
                return date.toLocalDate();
            }
            case Time time -> {
                return time.toLocalTime();
            }
            case Clob clob -> {
                return clobText(clob);
            }
            case Collection<?> collection -> {
                return collection.stream().map(item -> item == null ? "" : String.valueOf(item))
                        .collect(Collectors.joining(","));
            }
            case Object[] array -> {
                return Arrays.stream(array).map(item -> item == null ? "" : String.valueOf(item))
                        .collect(Collectors.joining(","));
            }
            default -> {
            }
        }
        //驱动专有类型（如 oracle.sql.TIMESTAMP、达梦的扩展类型）同样无内置转换器，兜底转文本避免整批失败
        var typeName = value.getClass().getName();
        if (typeName.startsWith("java.sql.") || typeName.startsWith("oracle.sql.") || typeName.startsWith("dm.jdbc.")) {
            return String.valueOf(value);
        }
        return value;
    }

    /**
     * 读取 CLOB 文本：流式取数返回 JDBC Clob 对象，读取失败记日志并置空，不影响其余列写出
     *
     * @param clob CLOB 值
     * @return 文本内容（空串表示读取失败或无内容）
     */
    static String clobText(Clob clob) {
        try {
            long length = clob.length();
            return length <= 0 ? "" : clob.getSubString(1, (int) Math.min(length, Integer.MAX_VALUE));
        } catch (SQLException e) {
            log.warn("业务导出读取 CLOB 失败", e);
            return "";
        }
    }

    /**
     * 查询方案归属的数据模型ID（控制器按模型校验业务权限用）
     *
     * @param planId 查询方案ID
     * @return 数据模型ID
     */
    @Override
    public Long planModelId(Long planId) {
        return bizQueryPlanService.getById(planId).getModelId();
    }

    /**
     * 列表筛选下拉的库内去重值（脚本模式的列表取数结果与库内去重值口径不同，直接拒绝）
     *
     * @param modelId 数据模型ID
     * @param field   字段列名
     * @return 去重值列表
     */
    @Override
    public List<String> searchOptions(Long modelId, String field) {
        if (bizQueryPlanService.hasEnabledScriptPlan(modelId, SCENE_LIST)) {
            throw new BusinessException(ERR_QUERY_DENIED,
                    "该模型的列表由查询脚本提供，不支持按库内去重值筛选");
        }
        return bizDataService.searchOptions(modelId, field);
    }

    /**
     * 写入调用计数与运行日志：计数无条件累加（含模型直查成功），日志仍按原口径只记失败/慢查询/脚本与钩子调用
     *
     * @param trace      运行轨迹
     * @param startNanos 起始纳秒时间
     * @param rowCount   返回行数
     * @param totalMode  总数语义
     * @param success    是否成功
     * @param error      错误摘要
     */
    private void writeRunLog(RunTrace trace, long startNanos, int rowCount, String totalMode,
                             boolean success, String error) {
        long costMs = (System.nanoTime() - startNanos) / 1_000_000;
        boolean scriptMode = !MODE_MODEL.equals(trace.mode);
        boolean slow = costMs >= bizQueryRunLogService.slowThresholdMs();
        var plan = trace.plan;
        Long scriptId = trace.scriptId != null ? trace.scriptId : (plan == null ? null : plan.getScriptId());
        bizQueryRunLogService.count(trace.modelId, trace.scene, scriptId, trace.scriptVersion, costMs, success, error);
        if (!success || scriptMode || slow) {
            bizQueryRunLogService.record(trace.modelId, trace.scene, plan == null ? null : plan.getId(),
                    scriptId, trace.scriptVersion, costMs, rowCount, totalMode, success, error);
        }
    }

    /**
     * 分页结果的总数语义（模型直查恒为精确）
     *
     * @param result 分页结果
     * @return 总数语义
     */
    private static String totalModeOf(EasyPageResult<Map<String, Object>> result) {
        return result instanceof BizPageResult pageResult ? pageResult.getTotalMode() : TOTAL_EXACT;
    }

    /**
     * 异常摘要（优先业务消息，缺失时退回异常类名）
     *
     * @param e 异常
     * @return 摘要文本
     */
    private static String errorSummary(RuntimeException e) {
        var message = e.getMessage();
        return StringUtils.isEmpty(message) ? e.getClass().getSimpleName() : message;
    }

    /**
     * 分页查询副本（钩子覆盖与注入条件合并共用，均不修改原请求对象）
     *
     * @param source 原分页查询
     * @return 副本
     */
    private static BizDataPageQuery copyPageQuery(BizDataPageQuery source) {
        var copy = new BizDataPageQuery();
        copy.setModelId(source.getModelId());
        copy.setPageNum(source.getPageNum());
        copy.setPageSize(source.getPageSize());
        copy.setFilters(source.getFilters());
        copy.setOrders(source.getOrders());
        copy.setPlanId(source.getPlanId());
        copy.setParams(source.getParams());
        copy.setInjectedFilters(source.getInjectedFilters());
        return copy;
    }

    /**
     * 模型/脚本方式合并平台注入条件（与前端 mergeRequestFilters 同口径：同字段以注入条件覆盖，
     * 其余条件追加；无注入条件时原样返回，保持存量行为）
     *
     * @param query 分页查询
     * @return 合并后的查询（原对象或副本）
     */
    static BizDataPageQuery mergeInjectedFilters(BizDataPageQuery query) {
        if (ListUtils.isEmpty(query.getInjectedFilters())) {
            return query;
        }
        var merged = copyPageQuery(query);
        var injectedFields = new HashSet<String>();
        for (var filter : query.getInjectedFilters()) {
            if (filter != null && filter.getField() != null) {
                injectedFields.add(filter.getField());
            }
        }
        var filters = new ArrayList<BizDataFilter>();
        if (query.getFilters() != null) {
            for (var filter : query.getFilters()) {
                if (filter == null || filter.getField() == null || !injectedFields.contains(filter.getField())) {
                    filters.add(filter);
                }
            }
        }
        filters.addAll(query.getInjectedFilters());
        merged.setFilters(filters);
        return merged;
    }

    /**
     * 从查询参数取关键字（列表检索由 filters 承担，关键字仅透传给脚本/钩子）
     *
     * @param query 分页查询
     * @return 关键字；未提供时为 null
     */
    private static String keywordOf(BizDataPageQuery query) {
        var value = query.getParams() == null ? null : query.getParams().get(KEYWORD_PARAM);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 解析并校验查询方案处于启用状态、且（传入模型时）归属于该模型
     *
     * @param planId  查询方案ID
     * @param modelId 数据模型ID（可为空，为空时只校验方案本身）
     * @return 查询方案
     */
    private BizQueryPlanDTO resolvePlan(Long planId, Long modelId) {
        AssertUtils.notNull(planId, "查询方案ID不能为空");
        var plan = bizQueryPlanService.getById(planId);
        if (modelId != null) {
            AssertUtils.isTrue(plan.getModelId().equals(modelId), "查询方案与数据模型不匹配");
        }
        AssertUtils.isTrue(Boolean.TRUE.equals(plan.getEnabled()), "查询方案[" + plan.getName() + "]已停用");
        return plan;
    }

    /**
     * 取方案绑定的已发布查询脚本（运行期解析当前生效版本）
     *
     * @param plan 查询方案
     * @return 查询脚本详情
     */
    private BizQueryScriptDTO requireScript(BizQueryPlanDTO plan) {
        AssertUtils.notNull(plan.getScriptId(), "查询方案[" + plan.getName() + "]未绑定查询脚本");
        return bizQueryScriptService.getPublished(plan.getScriptId());
    }

    /**
     * 模型直查按标识取数（500 分片 in 查询，避免大批量标识超出单条 SQL 参数上限）
     *
     * @param modelId 数据模型ID
     * @param ids     已去重的标识集合
     * @return 数据行列表
     */
    private List<Map<String, Object>> readModelByIds(Long modelId, List<Long> ids) {
        var rows = new ArrayList<Map<String, Object>>(ids.size());
        for (var chunk : ListUtils.splitList(ids, IDS_CHUNK)) {
            var filter = new BizDataFilter();
            filter.setField(Entity.Fields.id);
            filter.setOp(BizDataFilterOp.in);
            filter.setValue(chunk);
            rows.addAll(bizDataService.readRows(modelId, List.of(filter), null, 0, chunk.size()));
        }
        return rows;
    }

    /**
     * 把数据行按唯一标识建索引（ID 列跨数据库返回类型不一，按 Number/字符串安全转换）
     *
     * @param rows 数据行列表
     * @return 数据ID → 行
     */
    private static Map<Long, Map<String, Object>> toIdMap(List<Map<String, Object>> rows) {
        var byId = new LinkedHashMap<Long, Map<String, Object>>(rows.size());
        for (var row : rows) {
            var id = idOf(row.get(Entity.Fields.id));
            if (id != null) {
                byId.put(id, row);
            }
        }
        return byId;
    }

    /**
     * 按标识查询方案覆盖引用回填（R3）：被引用模型配置了脚本方式按标识方案时，
     * 引用属性以脚本返回值为准覆盖模型直查回填的结果（无方案零影响）
     *
     * @param modelId 当前模型ID
     * @param rows    当前页数据行（原地回填合成键）
     */
    private void applyPlanRefBackfill(Long modelId, List<Map<String, Object>> rows) {
        if (ListUtils.isEmpty(rows)) {
            return;
        }
        var meta = metaService.getMeta(modelId);
        if (meta == null) {
            return;
        }
        var refFields = meta.getFields().stream()
                .filter(field -> BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(field.getType()))
                .filter(field -> BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE.equals(field.getObjectSource()))
                .filter(field -> field.getRefModelId() != null)
                .toList();
        if (refFields.isEmpty()) {
            return;
        }
        for (var refField : refFields) {
            var plan = bizQueryPlanService.getByModelAndScene(refField.getRefModelId(), SCENE_BY_IDS);
            if (plan == null || !MODE_SCRIPT.equals(plan.getMode())) {
                continue;
            }
            var refIds = rows.stream().map(row -> idOf(row.get(refField.getFieldKey())))
                    .filter(Objects::nonNull).distinct().toList();
            if (refIds.isEmpty()) {
                continue;
            }
            var refRows = byIds(refField.getRefModelId(), plan.getId(), refIds);
            if (refRows.isEmpty()) {
                continue;
            }
            var refMeta = metaService.getMeta(refField.getRefModelId());
            if (refMeta == null) {
                continue;
            }
            var expandable = refMeta.getFields().stream()
                    .filter(field -> !BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(field.getType()))
                    .filter(field -> !Boolean.TRUE.equals(field.getHidden()))
                    .toList();
            if (expandable.isEmpty()) {
                continue;
            }
            for (var row : rows) {
                var refRow = refRows.get(idOf(row.get(refField.getFieldKey())));
                if (refRow == null) {
                    continue;
                }
                for (var attr : expandable) {
                    row.put(refField.getFieldKey() + BizDesignFieldConstants.REF_ATTR_SEPARATOR + attr.getFieldKey(),
                            refRow.get(attr.getFieldKey()));
                }
            }
        }
    }

    /**
     * 标识列值安全转 Long
     *
     * @param value 列值
     * @return Long；为空或不可解析时返回 null
     */
    private static Long idOf(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * 选项文本安全转换（空值显示空串，避免前端出现 "null"）
     *
     * @param value 字段值
     * @return 文本
     */
    private static String textOf(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 注入条件校验后的行集（行、告警与总数语义）
     *
     * @param rows      过滤后的行
     * @param warnings  告警
     * @param totalMode 总数语义
     */
    private record FilteredRows(List<Map<String, Object>> rows, List<String> warnings, String totalMode) {
    }

    /**
     * 导出结果（文件句柄与实际导出行数）
     *
     * @param file     导出文件句柄
     * @param rowCount 实际导出行数
     */
    private record ExportOutcome(BizExportFile file, int rowCount) {
    }

    /**
     * 导出表头解析结果
     *
     * @param keys     导出列键（顺序与表头一致）
     * @param headList 表头结构（外层为列，内层为该列的单级表头）
     * @param fileName 文件名主干（不含时间戳与扩展名）
     */
    private record ExportHead(List<String> keys, List<List<String>> headList, String fileName) {
    }

    /**
     * 导出行数计数器：累计超过上限立即失败（不截断，已写入的临时文件整体作废）。
     * <p>包内可见供导出分批单测断言「恰好等于上限放行、超过上限中断」的边界。</p>
     */
    static final class ExportRowCounter {
        /**
         * 行数上限
         */
        private final int limit;
        /**
         * 已处理行数回调（每批触发一次；null 表示不汇报）
         */
        private final IntConsumer onProgress;
        /**
         * 已写入行数
         */
        private int rows;

        /**
         * @param limit 行数上限
         */
        ExportRowCounter(int limit) {
            this(limit, null);
        }

        /**
         * @param limit      行数上限
         * @param onProgress 已处理行数回调（可为 null）
         */
        ExportRowCounter(int limit, IntConsumer onProgress) {
            this.limit = limit;
            this.onProgress = onProgress;
        }

        /**
         * 累计行数并在超过上限时失败，未超限时回调当前累计值
         *
         * @param count 本批行数
         */
        void add(int count) {
            rows += count;
            if (rows > limit) {
                throw new BusinessException(ERR_MEMORY_OVERFLOW,
                        "导出数据量超过上限[" + limit + "]，请缩小范围");
            }
            if (onProgress != null) {
                onProgress.accept(rows);
            }
        }

        /**
         * @return 已写入行数
         */
        int rows() {
            return rows;
        }

        /**
         * @return 行数上限（脚本方式导出据此在上限处截断）
         */
        int limit() {
            return limit;
        }
    }

    /**
     * 解析导出列单元格类型：与表头列一一对齐，方案未标记的列按文本处理
     *
     * @param plan 导出方案（可为空，为空时全部按文本）
     * @param keys 导出列键（顺序与表头一致）
     * @return 与 keys 等长的列类型列表
     */
    static List<BizExportCellType> resolveExportCellTypes(BizQueryPlanDTO plan, List<String> keys) {
        var declared = plan == null ? null : plan.getExportCellTypes();
        var types = new ArrayList<BizExportCellType>(keys.size());
        for (var key : keys) {
            var type = declared == null ? null : declared.get(key);
            types.add(type == null ? BizExportCellType.TEXT : type);
        }
        return types;
    }

    /**
     * 解析字段值中的文件ID清单：兼容单值、集合、数组与 JSON 数组文本（数组字段按文本落库）
     *
     * @param value 字段值
     * @return 文件ID清单（解析不出的项忽略）
     */
    static List<Long> fileIdsOf(Object value) {
        if (value == null) {
            return List.of();
        }
        var fileIds = new ArrayList<Long>();
        if (value instanceof Collection<?> collection) {
            for (var item : collection) {
                addFileId(fileIds, item);
            }
            return fileIds;
        }
        if (value instanceof Object[] array) {
            for (var item : array) {
                addFileId(fileIds, item);
            }
            return fileIds;
        }
        //数组字段以 JSON 数组文本落库，这里同时容忍 [1,2] 与 1,2 两种形态
        var text = String.valueOf(value).replaceAll("[\\[\\]\"'\\s]", "");
        for (var part : text.split("[,;]")) {
            addFileId(fileIds, part);
        }
        return fileIds;
    }

    /**
     * 追加一个文件ID（非数字静默忽略）
     *
     * @param target 目标清单
     * @param item   原始值
     */
    private static void addFileId(List<Long> target, Object item) {
        if (item == null) {
            return;
        }
        var text = String.valueOf(item).trim();
        if (text.isEmpty()) {
            return;
        }
        try {
            target.add(Long.parseLong(text));
        } catch (NumberFormatException ignored) {
            //字段值不是文件ID时按无附件处理，不中断导出
        }
    }

    /**
     * 行主键（附件链接的业务数据上下文），行内没有 id 时返回 null
     *
     * @param row 数据行
     * @return 业务数据ID
     */
    static Long rowIdOf(Map<String, Object> row) {
        var value = row.get(Entity.Fields.id);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析 PNG/JPEG 图片像素尺寸
     *
     * @param image 图片字节
     * @return {宽, 高}；非 PNG/JPEG 或解析失败返回 null
     */
    static int[] imageSize(byte[] image) {
        if (image == null || image.length < 24) {
            return null;
        }
        if (isPng(image)) {
            int width = readInt(image, 16);
            int height = readInt(image, 20);
            return width > 0 && height > 0 ? new int[]{width, height} : null;
        }
        return jpegSize(image);
    }

    /**
     * 是否 PNG（8 字节固定文件头）
     *
     * @param image 图片字节
     * @return true 表示 PNG
     */
    private static boolean isPng(byte[] image) {
        return (image[0] & 0xFF) == 0x89 && image[1] == 0x50 && image[2] == 0x4E && image[3] == 0x47
                && image[4] == 0x0D && image[5] == 0x0A && image[6] == 0x1A && image[7] == 0x0A;
    }

    /**
     * 解析 JPEG 尺寸：扫描 SOF 段（SOS 之后是熵编码数据，不再有尺寸信息）
     *
     * @param image 图片字节
     * @return {宽, 高}；非 JPEG 或解析失败返回 null
     */
    private static int[] jpegSize(byte[] image) {
        if ((image[0] & 0xFF) != 0xFF || (image[1] & 0xFF) != 0xD8) {
            return null;
        }
        int index = 2;
        while (index + 8 < image.length) {
            if ((image[index] & 0xFF) != 0xFF) {
                index++;
                continue;
            }
            int marker = image[index + 1] & 0xFF;
            //填充字节与 SOS/EOI 标记：后续不再有尺寸段
            if (marker == 0xFF) {
                index++;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9) {
                return null;
            }
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                int height = ((image[index + 5] & 0xFF) << 8) | (image[index + 6] & 0xFF);
                int width = ((image[index + 7] & 0xFF) << 8) | (image[index + 8] & 0xFF);
                return width > 0 && height > 0 ? new int[]{width, height} : null;
            }
            int length = ((image[index + 2] & 0xFF) << 8) | (image[index + 3] & 0xFF);
            if (length < 2) {
                return null;
            }
            index += 2 + length;
        }
        return null;
    }

    /**
     * 读取大端 32 位整数
     *
     * @param data  字节数组
     * @param index 起始下标
     * @return 整数值
     */
    private static int readInt(byte[] data, int index) {
        return ((data[index] & 0xFF) << 24) | ((data[index + 1] & 0xFF) << 16)
                | ((data[index + 2] & 0xFF) << 8) | (data[index + 3] & 0xFF);
    }

    /**
     * 导出单元格渲染器（一次导出一个实例）：按列类型产出单元格值。
     * <p>IMAGE 列把文件字节内嵌到单元格，读取失败、非 PNG/JPEG 或超过大小上限时整格降级为下载链接；
     * FILE 列写文件名 + 下载链接，多个文件换行展示。链接必须带业务上下文参数才能通过平台访问校验，
     * 站点根地址（异步线程无请求上下文，由导出请求快照带入）或行 id 缺失时不生成链接。</p>
     */
    static final class ExportCellRenderer {
        /**
         * 导出列键（顺序与表头一致）
         */
        private final List<String> keys;
        /**
         * 每列的单元格类型
         */
        private final List<BizExportCellType> types;
        /**
         * 数据模型ID（附件链接的业务上下文）
         */
        private final Long modelId;
        /**
         * 站点根地址（含上下文路径，不含末尾斜杠）
         */
        private final String baseUrl;
        /**
         * 文件服务
         */
        private final IFileService fileService;
        /**
         * 图片字节缓存：null 值表示读取失败或格式不合规（LRU，同一文件在多行出现时只读一次）
         */
        private final Map<Long, Optional<byte[]>> imageCache = new LinkedHashMap<>(16, 0.75F, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Optional<byte[]>> eldest) {
                return size() > EXPORT_IMAGE_CACHE_SIZE;
            }
        };
        /**
         * 文件名缓存（LRU，避免逐行回表）
         */
        private final Map<Long, String> nameCache = new LinkedHashMap<>(16, 0.75F, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                return size() > EXPORT_FILE_NAME_CACHE_SIZE;
            }
        };

        /**
         * @param keys        导出列键
         * @param types       每列的单元格类型
         * @param modelId     数据模型ID
         * @param baseUrl     站点根地址（可为空，为空时附件只写文件名/ID，不生成链接）
         * @param fileService 文件服务
         */
        ExportCellRenderer(List<String> keys, List<BizExportCellType> types, Long modelId,
                           String baseUrl, IFileService fileService) {
            this.keys = keys;
            this.types = types;
            this.modelId = modelId;
            this.baseUrl = baseUrl;
            this.fileService = fileService;
        }

        /**
         * 按列顺序生成一行的单元格值
         *
         * @param row 数据行
         * @return 单元格值列表
         */
        List<Object> line(Map<String, Object> row) {
            var cells = new ArrayList<>(keys.size());
            for (int i = 0; i < keys.size(); i++) {
                var key = keys.get(i);
                var type = types.get(i);
                if (BizExportCellType.IMAGE == type) {
                    cells.add(imageCell(row, key));
                } else if (BizExportCellType.FILE == type) {
                    cells.add(fileCell(row, key));
                } else {
                    cells.add(cellText(row.get(key)));
                }
            }
            return cells;
        }

        /**
         * 图片单元格：能取到的图片内嵌横排，取不到的降级为附件链接
         *
         * @param row 数据行
         * @param key 字段键
         * @return 单元格值
         */
        private Object imageCell(Map<String, Object> row, String key) {
            var fileIds = fileIdsOf(row.get(key));
            if (fileIds.isEmpty()) {
                return "";
            }
            var rowId = rowIdOf(row);
            var images = new ArrayList<byte[]>();
            var fallbackNames = new ArrayList<String>();
            Long fallbackId = null;
            for (var fileId : fileIds) {
                var bytes = imageBytes(fileId);
                if (bytes != null) {
                    images.add(bytes);
                    continue;
                }
                fallbackNames.add(fileName(fileId));
                if (fallbackId == null) {
                    fallbackId = fileId;
                }
            }
            if (images.isEmpty()) {
                //一张都取不到：整格退化为文件链接，至少能点开原始附件
                return linkCell(String.join("、", fallbackNames), linkOf(fileIds.getFirst(), rowId));
            }
            var content = layoutImages(images);
            var cellData = MediaCell.ofImages(content);
            if (!fallbackNames.isEmpty()) {
                //部分图片降级：保留失败项文件名并挂第一个失败项的链接
                cellData = MediaCell.ofImagesAndText(content, String.join("、", fallbackNames),
                        linkOf(fallbackId, rowId));
            }
            return cellData;
        }

        /**
         * 文件单元格：文件名换行排列，首个文件挂下载链接
         *
         * @param row 数据行
         * @param key 字段键
         * @return 单元格值
         */
        private Object fileCell(Map<String, Object> row, String key) {
            var fileIds = fileIdsOf(row.get(key));
            if (fileIds.isEmpty()) {
                return "";
            }
            var names = new ArrayList<String>(fileIds.size());
            for (var fileId : fileIds) {
                names.add(fileName(fileId));
            }
            return linkCell(String.join("\n", names), linkOf(fileIds.getFirst(), rowIdOf(row)));
        }

        /**
         * 构造带超链接的文本单元格
         *
         * @param text 单元格文本
         * @param url  链接地址（为空时只写文本）
         * @return 单元格值
         */
        private static Object linkCell(String text, String url) {
            return MediaCell.ofText(text, url);
        }

        /**
         * 附件下载链接：平台文件服务要求带业务上下文参数才能通过访问校验
         *
         * @param fileId 文件ID
         * @param rowId  业务数据ID
         * @return 下载链接（站点地址或行 id 缺失时返回 null）
         */
        private String linkOf(Long fileId, Long rowId) {
            if (fileId == null || rowId == null || StringUtils.isEmpty(baseUrl)) {
                return null;
            }
            return baseUrl + "/common/file?id=" + fileId + "&attachment=false"
                    + "&contextType=BIZ_DATA&contextId=" + rowId + "&contextModelId=" + modelId;
        }

        /**
         * 读取图片字节：仅接受 PNG/JPEG 且不超过大小上限，其余返回 null 由调用方降级为链接
         *
         * @param fileId 文件ID
         * @return 图片字节
         */
        private byte[] imageBytes(Long fileId) {
            var cached = imageCache.get(fileId);
            if (cached != null) {
                return cached.orElse(null);
            }
            byte[] image = null;
            try {
                var bytes = fileService.readBytes(fileId);
                if (bytes != null && bytes.length > 0 && bytes.length <= EXPORT_IMAGE_MAX_BYTES
                        && imageSize(bytes) != null) {
                    image = bytes;
                }
            } catch (RuntimeException e) {
                log.warn("业务导出读取图片[{}]失败，已降级为链接", fileId, e);
            }
            imageCache.put(fileId, Optional.ofNullable(image));
            return image;
        }

        /**
         * 文件名（取不到时回退为文件ID文本）
         *
         * @param fileId 文件ID
         * @return 展示文本
         */
        private String fileName(Long fileId) {
            var cached = nameCache.get(fileId);
            if (cached != null) {
                return cached;
            }
            String name = null;
            try {
                name = fileService.getName(fileId);
            } catch (RuntimeException e) {
                log.warn("业务导出读取文件名[{}]失败", fileId, e);
            }
            var text = StringUtils.isEmpty(name) ? String.valueOf(fileId) : name;
            nameCache.put(fileId, text);
            return text;
        }

        /**
         * 图片排版：等比缩放后在单元格内横向排列，多图按可用宽度均分
         *
         * @param images 图片字节（均已通过格式与尺寸校验）
         * @return 图片锚点数据
         */
        private static List<MediaCell.Image> layoutImages(List<byte[]> images) {
            int count = images.size();
            int available = EXPORT_IMAGE_COLUMN_PX - 2 * EXPORT_IMAGE_PADDING_PX
                    - (count - 1) * EXPORT_IMAGE_GAP_PX;
            //图片数量过多时不再继续压缩，宁可越出列宽也保证可见
            int slot = Math.max(24, available / count);
            int rowHeight = EXPORT_IMAGE_HEIGHT_PX + 2 * EXPORT_IMAGE_PADDING_PX;
            var list = new ArrayList<MediaCell.Image>(count);
            for (int i = 0; i < count; i++) {
                var image = images.get(i);
                var size = imageSize(image);
                double scale = Math.min((double) slot / size[0], (double) EXPORT_IMAGE_HEIGHT_PX / size[1]);
                int width = Math.max(1, (int) Math.round(size[0] * scale));
                int height = Math.max(1, (int) Math.round(size[1] * scale));
                int left = EXPORT_IMAGE_PADDING_PX + i * (slot + EXPORT_IMAGE_GAP_PX);
                int top = EXPORT_IMAGE_PADDING_PX + (EXPORT_IMAGE_HEIGHT_PX - height) / 2;
                list.add(new MediaCell.Image(image, left, top,
                        Math.max(0, EXPORT_IMAGE_COLUMN_PX - left - width),
                        Math.max(0, rowHeight - top - height)));
            }
            return list;
        }
    }

    /**
     * 导出表排版处理器：sheet 创建后按表头标题估算列宽（媒体列取固定像素宽与标题所需宽的较大值），
     * 写入时把表头行高固定为 18 磅，媒体列再按图片/多文件换行抬高数据行。
     * <p>列宽与 {@link ExportCellRenderer} 的图片锚点共用同一像素宽度，二者必须保持一致，
     * 否则内嵌图片会越出单元格或留有空白。处理器排在样式处理器之后，避免换行样式被全局样式覆盖。</p>
     */
    static final class ExportMediaCellHandler implements CellWriteHook, SheetWriteHook {
        /**
         * 表头行高（磅）
         */
        static final float EXPORT_HEAD_ROW_POINTS = 18F;
        /**
         * 表头估算列宽上限（字符宽）
         */
        static final int EXPORT_TITLE_MAX_UNITS = 60;
        /**
         * 表头估算左右留白（字符宽）
         */
        private static final int EXPORT_TITLE_PADDING_UNITS = 2;
        /**
         * 最小列宽（字符宽，POI 默认约 8.43）
         */
        private static final int EXPORT_TITLE_MIN_UNITS = 9;
        /**
         * 每列的单元格类型
         */
        private final List<BizExportCellType> types;
        /**
         * 每列的表头标题（用于估算列宽；缺省为空时不参与估算）
         */
        private final List<String> headers;

        /**
         * @param types 每列的单元格类型
         */
        ExportMediaCellHandler(List<BizExportCellType> types) {
            this(types, List.of());
        }

        /**
         * @param types   每列的单元格类型
         * @param headers 每列的表头标题（顺序与导出列一致）
         */
        ExportMediaCellHandler(List<BizExportCellType> types, List<String> headers) {
            this.types = types;
            this.headers = headers == null ? List.of() : headers;
        }

        @Override
        public void afterSheetCreate(Sheet sheet) {
            for (int i = 0; i < types.size(); i++) {
                int units = Math.max(EXPORT_TITLE_MIN_UNITS,
                        titleWidthUnits(i < headers.size() ? headers.get(i) : null));
                var type = types.get(i);
                if (BizExportCellType.IMAGE == type) {
                    units = Math.max(units, pixelUnits(EXPORT_IMAGE_COLUMN_PX));
                } else if (BizExportCellType.FILE == type) {
                    units = Math.max(units, pixelUnits(EXPORT_FILE_COLUMN_PX));
                }
                sheet.setColumnWidth(i, Math.max(256, units * 256));
            }
        }

        @Override
        public void afterCellWrite(ExcelSheet sheet, Cell cell, int rowIndex, int columnIndex, Object value, boolean head) {
            if (cell == null || columnIndex >= types.size()) {
                return;
            }
            //表头为第 0 行：行高固定，不参与媒体行高逻辑
            if (head) {
                cell.getRow().setHeightInPoints(EXPORT_HEAD_ROW_POINTS);
                return;
            }
            var row = cell.getRow();
            var type = types.get(columnIndex);
            if (BizExportCellType.IMAGE == type) {
                if (value instanceof MediaCell media && !media.getImages().isEmpty()) {
                    raiseRowHeight(row, EXPORT_IMAGE_ROW_POINTS);
                }
                return;
            }
            if (BizExportCellType.FILE != type) {
                return;
            }
            var text = mediaText(value);
            if (text == null || !text.contains("\n")) {
                return;
            }
            //全局内容样式是单行，多文件换行需按单元格开启（换行样式为工作簿级复用）
            cell.setCellStyle(sheet.getWorkbook().wrappedBodyStyle());
            long lines = text.chars().filter(ch -> ch == '\n').count() + 1;
            raiseRowHeight(row, Math.min((float) lines * EXPORT_TEXT_LINE_POINTS, EXPORT_TEXT_MAX_POINTS));
        }

        /**
         * 取单元格文本（媒体载荷取展示文本）
         *
         * @param value 单元格值
         * @return 文本，无文本返回 null
         */
        private static String mediaText(Object value) {
            if (value instanceof MediaCell media) {
                return media.getText();
            }
            return value == null ? null : String.valueOf(value);
        }

        /**
         * 抬高行高（同一行可能有多个媒体列，取最大需求）
         *
         * @param row    当前行
         * @param points 目标行高（磅）
         */
        private static void raiseRowHeight(Row row, float points) {
            if (row.getHeightInPoints() < points) {
                row.setHeightInPoints(points);
            }
        }

        /**
         * 像素宽度换算为字符列宽（1 个字符宽约 7 像素）
         *
         * @param pixels 像素宽度
         * @return 字符列宽
         */
        private static int pixelUnits(int pixels) {
            return Math.max(1, (int) Math.round((pixels - 5) / 7.0));
        }

        /**
         * 按表头标题估算列宽（字符）：中文/全角按 2 个字符计、其余按 1 个，另加左右留白 2 个字符，上限 60
         * <p>只按标题估算、不按内容自适应：长内容可能显示不全，但列宽稳定且不会挤压标题换行。</p>
         *
         * @param title 表头标题（可为空）
         * @return 字符列宽（空标题返回 0）
         */
        static int titleWidthUnits(String title) {
            if (StringUtils.isEmpty(title)) {
                return 0;
            }
            int units = EXPORT_TITLE_PADDING_UNITS;
            for (int i = 0; i < title.length(); i++) {
                units += title.charAt(i) >= '⺀' ? 2 : 1;
            }
            return Math.min(EXPORT_TITLE_MAX_UNITS, units);
        }
    }

    /**
     * 单次调用的运行轨迹（记录方案、取数方式与脚本版本，供运行日志与监控使用）
     */
    private static final class RunTrace {
        private final Long modelId;
        private final String scene;
        private BizQueryPlanDTO plan;
        private String mode = MODE_MODEL;
        private Long scriptId;
        private Integer scriptVersion;

        /**
         * @param modelId 数据模型ID
         * @param scene   读场景
         */
        private RunTrace(Long modelId, String scene) {
            this.modelId = modelId;
            this.scene = scene;
        }
    }
}
