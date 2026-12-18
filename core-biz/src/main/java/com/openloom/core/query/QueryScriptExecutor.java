package com.openloom.core.query;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizData.BizDataAggregateQuery;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataLookupQuery;
import com.openloom.core.domain.bizData.BizDataOrder;
import com.openloom.core.domain.bizData.BizDataPageQuery;
import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.domain.bizQuery.BizAggregateResult;
import com.openloom.core.domain.bizQuery.BizQueryParamDef;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.bizQuery.BizQueryScriptDTO;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.script.ScriptSecurityException;
import com.openloom.core.script.ScriptTimeoutException;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXACT_TOTAL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_FILTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_KEYWORD;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_SORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.DEFAULT_MEM_MAX_ROWS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_MEMORY_OVERFLOW;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_QUERY_DENIED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_FULL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_PAGED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOOKUP_FULL_MAX_ROWS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_SCRIPT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_TREE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.PAGING_MEMORY;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_BY_IDS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_LIST;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_LOOKUP;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_CALC;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_AFTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_BEFORE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_LOOKUP;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_BY_IDS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_PAGE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.TOTAL_EXACT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.TOTAL_UNKNOWN;

/**
 * 查询脚本执行器：编译校验、按场景执行、结果列投影与能力一致性校验。
 * <p>
 * 脚本契约（代码声明参数）：
 * <ul>
 * <li>{@code params}：查询上下文，含 {@code modelCode/pageNum/pageSize/filters/orders} 与方案参数值；</li>
 * <li>{@code read}：只读取数门面 {@link BizReadFacade}；</li>
 * <li>{@code log}：脚本日志器。</li>
 * </ul>
 * 分页脚本返回 {@code List<Map>} 或含 {@code rows}/{@code total} 的 {@code Map}；
 * 聚合脚本返回 {@code Map}（标量指标）。结果列按脚本声明列与模型字段交集投影，多余列丢弃并告警。
 * <p>
 * 安全：走 {@link OpenloomScripts#evalQuery}（独立沙箱评估器，禁用 JDBC/IO/网络/线程/反射），
 * 只读门面按脚本资源声明限制可访问模型；任何异常一律显式失败，不回落模型直查。
 */
@Component
@XSlf4j
public class QueryScriptExecutor {
    /**
     * 读场景 → 期望的查询脚本类型（包内可见：导出场景映射由单测断言）
     */
    static final Map<String, String> PLAN_SCENE_SCRIPT_TYPES = Map.of(
            SCENE_LIST, SCRIPT_QUERY_PAGE,
            SCENE_BY_IDS, SCRIPT_QUERY_BY_IDS,
            SCENE_LOOKUP, SCRIPT_LOOKUP,
            SCENE_AGGREGATE, SCRIPT_AGGREGATE,
            SCENE_EXPORT, SCRIPT_EXPORT);
    /**
     * 能力探测：过滤参数
     */
    private static final Pattern FILTER_TOKEN = Pattern.compile("\\bfilters\\b");
    /**
     * 能力探测：排序参数
     */
    private static final Pattern SORT_TOKEN = Pattern.compile("\\borders\\b");
    /**
     * 能力探测：关键字参数
     */
    private static final Pattern KEYWORD_TOKEN = Pattern.compile("\\bkeyword\\b");
    /**
     * 选择器选项契约：文本列键
     */
    private static final String LOOKUP_LABEL = "label";
    /**
     * 选择器选项契约：取值列键
     */
    private static final String LOOKUP_VALUE = "value";
    /**
     * 选择器选项：层级父级取值列键
     */
    private static final String LOOKUP_PARENT_VALUE = "parentValue";
    /**
     * 选择器选项：逐级加载的子层标记列键
     */
    private static final String LOOKUP_HAS_CHILDREN = "hasChildren";
    /**
     * 选择器选项允许出现在结果行中的非模型列（children 不在其中：平台按 value/parentValue 统一建树）
     */
    private static final Set<String> LOOKUP_OPTION_KEYS =
            Set.of(LOOKUP_LABEL, LOOKUP_VALUE, LOOKUP_PARENT_VALUE, LOOKUP_HAS_CHILDREN);

    @Inject
    private IBizDataService dataService;
    @Inject
    private BizModelMetaService metaService;

    /**
     * 构建查询脚本的代码声明（保存校验与执行共用同一声明，保证口径一致）
     * <p>必须声明返回类型：脚本引擎在未声明返回类型时生成 void 体并忽略脚本返回值，
     * 查询脚本的结果将全部丢失。脚本内容按方法体书写，用 {@code return} 交出结果。</p>
     *
     * @param content 脚本内容（JAVA 代码）
     * @return 带 3 个上下文参数声明与 Object 返回类型的代码声明
     */
    public static CodeSpec buildCodeSpec(String content) {
        return new CodeSpec(content).parameters(
                new ParamSpec("params", Map.class),
                new ParamSpec("read", BizReadFacade.class),
                new ParamSpec("log", Logger.class)).returnType(Object.class);
    }

    /**
     * 编译校验（不执行）
     *
     * @param content 脚本内容
     * @return 校验结果
     */
    public CompileCheckResult compileCheck(String content) {
        try {
            OpenloomScripts.compileQuery(buildCodeSpec(content));
            return new CompileCheckResult(true, null);
        } catch (ScriptSecurityException e) {
            return new CompileCheckResult(false, e.getMessage());
        } catch (Throwable e) {
            return new CompileCheckResult(false, rootMessage(e));
        }
    }

    /**
     * 探测脚本能力声明（基于代码中 filters/orders/keyword 标识符的词法扫描，
     * 保存/发布时提示声明不符；运行期能力校验以方案所需能力为准）
     *
     * @param content 脚本内容
     * @return 探测到的能力集合
     */
    public static Set<String> detectCapabilities(String content) {
        var caps = new HashSet<String>();
        if (content == null || content.isEmpty()) {
            return caps;
        }
        var code = stripComments(content);
        if (FILTER_TOKEN.matcher(code).find()) {
            caps.add(CAP_FILTER);
        }
        if (SORT_TOKEN.matcher(code).find()) {
            caps.add(CAP_SORT);
        }
        if (KEYWORD_TOKEN.matcher(code).find()) {
            caps.add(CAP_KEYWORD);
        }
        return caps;
    }

    /**
     * 按方案执行查询脚本（列表分页/选择器分页）
     *
     * @param plan   查询方案
     * @param script 已发布的查询脚本
     * @param query  分页请求
     * @return 执行结果
     */
    public QueryScriptResult execute(BizQueryPlanDTO plan, BizQueryScriptDTO script, BizDataPageQuery query) {
        var exec = prepare(plan, script);
        if (ListUtils.isNotEmpty(query.getFilters())) {
            denyIf(!exec.declaredCaps().contains(CAP_FILTER),
                    "查询脚本[" + script.getName() + "]未声明过滤能力，不能接收筛选条件");
        }
        if (ListUtils.isNotEmpty(query.getOrders())) {
            denyIf(!exec.declaredCaps().contains(CAP_SORT),
                    "查询脚本[" + script.getName() + "]未声明排序能力，不能接收排序条件");
        }
        if (SCRIPT_QUERY_PAGE.equals(script.getScene()) || SCRIPT_LOOKUP.equals(script.getScene())) {
            var params = buildParams(plan, query, exec.meta().getModel().getCode());
            return runPage(plan, script, query, exec.meta(), exec.facade(), params,
                    exec.requiredCaps().contains(CAP_EXACT_TOTAL), Set.of(), true);
        }
        throw new BusinessException(ERR_QUERY_DENIED,
                "查询脚本类型[" + script.getScene() + "]的取数通道尚未启用");
    }

    /**
     * 执行按标识批量查询脚本（R3）：一批标识一次传入，脚本必须批量返回且每行带唯一标识
     *
     * @param plan   按标识查询方案
     * @param script 已发布的按标识批量查询脚本
     * @param ids    唯一标识集合（已去重，调用方已校验上限）
     * @return 执行结果（total=返回行数，总数语义恒为精确）
     */
    public QueryScriptResult executeByIds(BizQueryPlanDTO plan, BizQueryScriptDTO script, List<Long> ids) {
        var exec = prepare(plan, script);
        denyIf(!SCRIPT_QUERY_BY_IDS.equals(script.getScene()),
                "查询脚本类型[" + script.getScene() + "]不能用于按标识批量取数");
        var params = new LinkedHashMap<String, Object>();
        params.put("modelCode", exec.meta().getModel().getCode());
        params.put("ids", ids);

        long start = System.nanoTime();
        var ret = run(script, exec.facade(), params);
        long costMs = (System.nanoTime() - start) / 1_000_000;

        var warningSet = new LinkedHashSet<String>();
        var rows = projectRows(extractRows(ret, script.getName()), strings(script.getDeclaredColumns()),
                visibleFieldKeys(exec.meta()), warningSet, script.getName(), Set.of(), true);

        var result = new QueryScriptResult();
        result.setRows(rows);
        result.setTotal((long) rows.size());
        result.setTotalMode(TOTAL_EXACT);
        result.setWarnings(new ArrayList<>(warningSet));
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        return result;
    }

    /**
     * 执行选择器查询脚本（R4）：按加载方式传入固定键，平台统一投影并建树
     * <p>固定参数：{@code optionFormat}、{@code loadMode} 恒传；关键字分页额外传 {@code keyword}（空串由调用方短路），
     * 全量关键字由组件本地过滤不传关键字；逐级加载额外传 {@code parentValue}（空表示根层）。</p>
     * <p>结果行契约：{@code value} 必填、{@code label} 可为空（回退为 value）；
     * 层级可返回 {@code parentValue}，平台统一建树；{@code children} 会被剖弃并告警。</p>
     *
     * @param plan     选择器方案
     * @param script   已发布的选择器查询脚本
     * @param query    选择器请求（关键字/父级取值/页码/每页行数）
     * @param format   选项数据格式（FLAT/TREE）
     * @param loadMode 选项加载方式（PAGED/FULL/LAZY）
     * @return 执行结果（rows 为选项行或根节点）
     */
    public QueryScriptResult executeLookup(BizQueryPlanDTO plan, BizQueryScriptDTO script, BizDataLookupQuery query,
                                           String format, String loadMode) {
        var exec = prepare(plan, script);
        denyIf(!SCRIPT_LOOKUP.equals(script.getScene()),
                "查询脚本类型[" + script.getScene() + "]不能用于选择器取数");
        boolean paged = LOAD_MODE_PAGED.equals(loadMode);
        if (paged) {
            denyIf(!exec.declaredCaps().contains(CAP_KEYWORD),
                    "查询脚本[" + script.getName() + "]未声明关键字搜索能力，不能用于选择器");
        }

        var pageQuery = new BizDataPageQuery();
        pageQuery.setModelId(query.getModelId());
        pageQuery.setPageNum(query.getPageNum());
        pageQuery.setPageSize(query.getPageSize());
        var params = buildParams(plan, pageQuery, exec.meta().getModel().getCode());
        params.put("optionFormat", format);
        params.put("loadMode", loadMode);
        if (paged) {
            params.put("keyword", query.getKeyword());
        } else if (!LOAD_MODE_FULL.equals(loadMode)) {
            params.put("parentValue", query.getParentValue());
        }

        var result = paged
                ? runPage(plan, script, pageQuery, exec.meta(), exec.facade(), params,
                        exec.requiredCaps().contains(CAP_EXACT_TOTAL), LOOKUP_OPTION_KEYS, false)
                : runLookupRows(script, exec.facade(), exec.meta(), params);
        if (!paged && result.getRows().size() > LOOKUP_FULL_MAX_ROWS) {
            throw new BusinessException(ERR_MEMORY_OVERFLOW,
                    "查询脚本[" + script.getName() + "]选项超过上限[" + LOOKUP_FULL_MAX_ROWS
                            + "]行，请缩小数据范围或改用分页加载方式");
        }
        var warnings = new ArrayList<>(result.getWarnings());
        for (var row : result.getRows()) {
            denyIf(row.get(LOOKUP_VALUE) == null,
                    "查询脚本[" + script.getName() + "]返回的选择器行缺少 value");
            if (row.get(LOOKUP_LABEL) == null) {
                row.put(LOOKUP_LABEL, String.valueOf(row.get(LOOKUP_VALUE)));
            }
        }
        if (OPTION_FORMAT_TREE.equals(format)) {
            result.setRows(LookupTreeAssembler.build(result.getRows(), warnings));
            result.setTotal((long) result.getRows().size());
        }
        result.setWarnings(warnings);
        return result;
    }

    /**
     * 执行选择器脚本（全量/逐级）：不做分页切页，取脚本返回的全部选项行并投影
     *
     * @param script 已发布的选择器查询脚本
     * @param facade 只读门面
     * @param meta   模型元数据
     * @param params 脚本参数
     * @return 执行结果
     */
    private QueryScriptResult runLookupRows(BizQueryScriptDTO script, BizReadFacade facade, ModelMeta meta,
                                            Map<String, Object> params) {
        long start = System.nanoTime();
        var ret = run(script, facade, params);
        long costMs = (System.nanoTime() - start) / 1_000_000;
        var warningSet = new LinkedHashSet<String>();
        var rows = projectRows(extractRows(ret, script.getName()), strings(script.getDeclaredColumns()),
                visibleFieldKeys(meta), warningSet, script.getName(), LOOKUP_OPTION_KEYS, false);
        var result = new QueryScriptResult();
        result.setRows(rows);
        result.setTotal((long) rows.size());
        result.setTotalMode(TOTAL_EXACT);
        result.setWarnings(new ArrayList<>(warningSet));
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        return result;
    }

    /**
     * 执行聚合查询脚本（R6）：脚本类型必须为聚合，返回值必须是聚合 Map（不含 rows/data）
     * <p>入参与分页查询同口径：{@code modelCode}、{@code filters}（Map 列表）与方案参数值合并后的顶层键；
     * 超时与沙箱语义复用 {@link #run}，任何异常显式失败，不回落模型直查。</p>
     *
     * @param plan   聚合查询方案
     * @param script 已发布的聚合查询脚本
     * @param query  聚合请求（筛选条件与查询参数）
     * @return 聚合结果（values 为脚本返回的标量指标）
     */
    public BizAggregateResult executeAggregate(BizQueryPlanDTO plan, BizQueryScriptDTO script,
                                               BizDataAggregateQuery query) {
        AssertUtils.notNull(query, "聚合查询参数不能为空");
        var exec = buildExecution(plan, script, false, true);
        denyIf(!SCRIPT_AGGREGATE.equals(script.getScene()),
                "查询脚本类型[" + script.getScene() + "]不能用于聚合取数");
        if (ListUtils.isNotEmpty(query.getFilters())) {
            denyIf(!exec.declaredCaps().contains(CAP_FILTER),
                    "查询脚本[" + script.getName() + "]未声明过滤能力，不能接收筛选条件");
        }
        var params = mergePlanParams(plan, query.getParams());
        params.put("modelCode", exec.meta().getModel().getCode());
        params.put("filters", toFilterMaps(query.getFilters()));

        long start = System.nanoTime();
        var ret = run(script, exec.facade(), params);
        long costMs = (System.nanoTime() - start) / 1_000_000;

        var aggregate = requireAggregate(ret);

        var result = new BizAggregateResult();
        result.setValues(aggregate);
        result.setTotalMode(TOTAL_EXACT);
        result.setWarnings(new ArrayList<>());
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        result.setMode(MODE_SCRIPT);
        return result;
    }

    /**
     * 执行导出查询脚本（EXPORT 类型）：不分页，脚本一次返回最终数据行。
     * <p>入参为方案参数（默认值+请求值）、{@code modelCode}、{@code filters} 与 {@code orders}，
     * 不注入 {@code pageNum/pageSize}；结果按脚本声明列与模型可见字段投影，多余列丢弃并告警。
     * 导出能力（{@code export}）由导出场景本身隐含，不作为脚本必须声明的能力；其余方案声明的能力
     * （过滤/排序/精确总数等）仍要求脚本显式声明，缺失即拒绝，避免脚本静默忽略下发条件。</p>
     *
     * @param plan    导出查询方案
     * @param script  已发布的导出查询脚本
     * @param query   导出条件（筛选/排序/参数，分页字段不参与）
     * @param maxRows 平台导出行数硬上限（小于等于0表示不限）：脚本返回行超过上限时在投影前截断，
     *                避免全量结果再做宽表投影把内存峰值放大到数倍
     * @return 执行结果（不超过上限的数据行，total 为实际返回行数）
     */
    public QueryScriptResult executeExport(BizQueryPlanDTO plan, BizQueryScriptDTO script, BizDataPageQuery query,
                                           int maxRows) {
        var exec = buildExecution(plan, script, true, false);
        for (var cap : exec.requiredCaps()) {
            if (CAP_EXPORT.equals(cap)) {
                continue;
            }
            denyIf(!exec.declaredCaps().contains(cap),
                    "查询脚本[" + script.getName() + "]未声明能力[" + cap + "]，不能用于当前导出方案");
        }
        if (ListUtils.isNotEmpty(query.getFilters())) {
            denyIf(!exec.declaredCaps().contains(CAP_FILTER),
                    "查询脚本[" + script.getName() + "]未声明过滤能力，不能接收筛选条件");
        }
        if (ListUtils.isNotEmpty(query.getOrders())) {
            denyIf(!exec.declaredCaps().contains(CAP_SORT),
                    "查询脚本[" + script.getName() + "]未声明排序能力，不能接收排序条件");
        }
        var params = buildParams(plan, query, exec.meta().getModel().getCode());

        long start = System.nanoTime();
        var ret = run(script, exec.facade(), params);
        long costMs = (System.nanoTime() - start) / 1_000_000;

        var warningSet = new LinkedHashSet<String>();
        var rawRows = extractRows(ret, script.getName());
        //脚本一次返回全量行：先按平台上限截断，再做宽表投影，内存峰值与投影开销都收敛到上限之内
        if (maxRows > 0 && rawRows.size() > maxRows) {
            log.warn("查询脚本[{}]返回[{}]行，超过导出上限[{}]行，已截断", script.getName(), rawRows.size(), maxRows);
            rawRows = new ArrayList<>(rawRows.subList(0, maxRows));
            warningSet.add("脚本返回行数超过导出上限[" + maxRows + "]行，本次导出已截断为前" + maxRows + "行");
        }
        var rows = projectRows(rawRows, strings(script.getDeclaredColumns()),
                visibleFieldKeys(exec.meta()), warningSet, script.getName(), Set.of(), false);

        var result = new QueryScriptResult();
        result.setRows(rows);
        result.setTotal((long) rows.size());
        result.setTotalMode(TOTAL_EXACT);
        result.setWarnings(new ArrayList<>(warningSet));
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        return result;
    }

    /**
     * 执行查询前/查询后钩子脚本：返回值必须是 Map（null 视为空 Map）
     * <p>钩子入参整体作为脚本 {@code params} 透传（键由调用方组装：modelCode/filters/orders/keyword/
     * pageNum/pageSize/params 或 modelCode/rows/total）；超时与沙箱语义复用 {@link #run}。
     * 钩子脚本不参与方案能力校验（能力声明只约束取数脚本）。</p>
     *
     * @param plan   钩子所在查询方案（列表场景）
     * @param script 已发布的钩子脚本
     * @param input  钩子入参
     * @return 钩子返回的 Map（null 视为空 Map）
     */
    public Map<String, Object> executeHook(BizQueryPlanDTO plan, BizQueryScriptDTO script, Map<String, Object> input) {
        AssertUtils.notNull(script, "查询脚本不能为空");
        denyIf(!SCRIPT_HOOK_BEFORE.equals(script.getScene()) && !SCRIPT_HOOK_AFTER.equals(script.getScene()),
                "查询脚本类型[" + script.getScene() + "]不能用于钩子取数");
        var exec = buildExecution(plan, script, false, false);
        var params = new LinkedHashMap<String, Object>();
        if (input != null) {
            params.putAll(input);
        }
        params.putIfAbsent("modelCode", exec.meta().getModel().getCode());

        var ret = run(script, exec.facade(), params);
        if (ret == null) {
            return new LinkedHashMap<>();
        }
        denyIf(!(ret instanceof Map<?, ?>), "钩子脚本[" + script.getName() + "]返回值必须是 Map");
        var source = (Map<?, ?>) ret;
        var result = new LinkedHashMap<String, Object>(source.size());
        for (var entry : source.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    /**
     * 执行字段计算脚本（CALC 类型）：入参为当前业务行字段值，返回值必须是 Map（键=输出字段）
     * <p>只读门面与沙箱语义同其他查询脚本：脚本不能写库，跨模型读取须在脚本 {@code resources} 内声明。</p>
     *
     * @param script  已发布的字段计算脚本
     * @param modelId 数据模型ID（提供 modelCode 与只读门面主模型）
     * @param input   计算入参（业务行字段值 + recordId）
     * @return 脚本返回值（键统一转为字符串）
     */
    public Map<String, Object> executeCalc(BizQueryScriptDTO script, Long modelId, Map<String, Object> input) {
        AssertUtils.notNull(script, "查询脚本不能为空");
        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        denyIf(!SCRIPT_CALC.equalsIgnoreCase(script.getScene()),
                "查询脚本类型[" + script.getScene() + "]不能用于字段计算");
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var allowed = new LinkedHashSet<String>();
        allowed.add(model.getCode());
        allowed.addAll(strings(script.getResources()));
        var facade = new BizReadFacade(dataService, metaService, model.getCode(), allowed);

        var params = new LinkedHashMap<String, Object>();
        if (input != null) {
            params.putAll(input);
        }
        params.putIfAbsent("modelCode", model.getCode());

        var ret = run(script, facade, params);
        if (ret == null) {
            return new LinkedHashMap<>();
        }
        denyIf(!(ret instanceof Map<?, ?>), "计算脚本[" + script.getName() + "]返回值必须是 Map");
        var source = (Map<?, ?>) ret;
        var result = new LinkedHashMap<String, Object>(source.size());
        for (var entry : source.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    /**
     * 公共前置：入参非空、模型存在、脚本类型与读场景匹配、方案能力均被脚本声明
     *
     * @param plan   查询方案
     * @param script 查询脚本
     * @return 执行上下文（模型元数据、只读门面、声明能力与方案所需能力）
     */
    private Execution prepare(BizQueryPlanDTO plan, BizQueryScriptDTO script) {
        return buildExecution(plan, script, true, true);
    }

    /**
     * 构造执行上下文：模型/门面恒校验，脚本类型与方案能力可按场景选择是否强校验
     * （钩子脚本类型不属于读场景映射，且不承担方案能力声明）
     *
     * @param plan           查询方案
     * @param script         查询脚本
     * @param assertSceneType 是否校验脚本类型与读场景匹配
     * @param assertCaps      是否校验方案声明的能力均被脚本声明
     * @return 执行上下文
     */
    private Execution buildExecution(BizQueryPlanDTO plan, BizQueryScriptDTO script,
                                     boolean assertSceneType, boolean assertCaps) {
        AssertUtils.notNull(plan, "查询方案不能为空");
        AssertUtils.notNull(script, "查询脚本不能为空");
        var meta = metaService.getMeta(plan.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + plan.getModelId() + "]不存在");
        if (assertSceneType) {
            assertScriptTypeMatches(plan.getScene(), script.getScene());
        }

        var declaredCaps = strings(script.getDeclaredCaps());
        var requiredCaps = plan.getCapabilities() == null ? List.<String>of() : plan.getCapabilities();
        if (assertCaps) {
            for (var cap : requiredCaps) {
                denyIf(!declaredCaps.contains(cap),
                        "查询脚本[" + script.getName() + "]未声明能力[" + cap + "]，不能用于当前方案");
            }
        }

        var model = meta.getModel();
        var facade = new BizReadFacade(dataService, metaService, model.getCode(),
                resolveAllowedModels(plan, script, model.getCode()));
        return new Execution(meta, facade, declaredCaps, requiredCaps);
    }

    /**
     * 试运行（只读、不做方案能力校验；用于脚本编辑器与发布前验证）
     *
     * @param script   查询脚本（草稿或已发布均可）
     * @param modelId  调试所用数据模型ID
     * @param params   试运行参数
     * @param pageNum  页码（空按1）
     * @param pageSize 每页行数（空按20，上限500）
     * @return 执行结果（含耗时、行数、列对照告警）
     */
    public QueryScriptResult debug(BizQueryScriptDTO script, Long modelId, Map<String, Object> params,
                                   Integer pageNum, Integer pageSize) {
        AssertUtils.notNull(script, "查询脚本不能为空");
        AssertUtils.notNull(modelId, "试运行必须指定数据模型");
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        var allowed = new LinkedHashSet<String>();
        allowed.add(model.getCode());
        allowed.addAll(strings(script.getResources()));
        var facade = new BizReadFacade(dataService, metaService, model.getCode(), allowed);

        var merged = new LinkedHashMap<String, Object>();
        if (params != null) {
            merged.putAll(params);
        }
        merged.putIfAbsent("modelCode", model.getCode());
        int pn = pageNum == null || pageNum < 1 ? 1 : pageNum;
        int ps = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 500);
        merged.put("pageNum", pn);
        merged.put("pageSize", ps);

        long start = System.nanoTime();
        var ret = run(script, facade, merged);
        long costMs = (System.nanoTime() - start) / 1_000_000;

        var rows = extractRows(ret, script.getName());
        var warningSet = new LinkedHashSet<String>();
        var declaredColumns = strings(script.getDeclaredColumns());
        var aggregate = extractAggregate(ret);
        if (declaredColumns.isEmpty()) {
            warningSet.add("脚本未声明返回列，试运行按实际返回展示");
        } else if (aggregate != null) {
            // 聚合/计算类脚本返回单层 Map 而非数据行，按返回键核对声明列（不做模型字段投影）
            for (var column : declaredColumns) {
                if (!aggregate.containsKey(column)) {
                    warningSet.add("声明列[" + column + "]未出现在返回结果中");
                }
            }
        } else {
            rows = projectRows(rows, declaredColumns, visibleFieldKeys(meta), warningSet, script.getName(),
                    Set.of(), true);
            for (var column : declaredColumns) {
                if (rows.stream().noneMatch(row -> row.containsKey(column))) {
                    warningSet.add("声明列[" + column + "]未出现在返回行中");
                }
            }
        }

        var result = new QueryScriptResult();
        result.setRows(rows);
        var total = extractTotal(ret);
        result.setTotal(total == null ? (long) rows.size() : total);
        result.setTotalMode(total == null ? TOTAL_UNKNOWN : TOTAL_EXACT);
        result.setAggregate(aggregate);
        result.setWarnings(new ArrayList<>(warningSet));
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        return result;
    }

    /**
     * 执行分页脚本（服务端分页/内存分页）
     *
     * @param plan               查询方案
     * @param script             查询脚本
     * @param query              分页请求
     * @param meta               模型元数据
     * @param facade             只读门面
     * @param params             脚本参数
     * @param exactTotalRequired 方案是否要求精确总数
     * @param extraAllowed       允许出现在结果行中的非模型列（选择器 label/value）
     * @param requireId          是否要求每行带唯一标识
     * @return 执行结果
     */
    private QueryScriptResult runPage(BizQueryPlanDTO plan, BizQueryScriptDTO script, BizDataPageQuery query,
                                      ModelMeta meta, BizReadFacade facade, Map<String, Object> params,
                                      boolean exactTotalRequired, Set<String> extraAllowed, boolean requireId) {
        boolean memory = PAGING_MEMORY.equals(plan.getPagingMode());
        int maxRows = plan.getMaxRows() == null ? DEFAULT_MEM_MAX_ROWS : plan.getMaxRows();
        params.put("pageNum", memory ? 1 : query.getPageNum());
        params.put("pageSize", memory ? maxRows + 1 : query.getPageSize());

        long start = System.nanoTime();
        var ret = run(script, facade, params);
        long costMs = (System.nanoTime() - start) / 1_000_000;

        var rawRows = extractRows(ret, script.getName());
        var total = extractTotal(ret);
        var warningSet = new LinkedHashSet<String>();
        var rows = projectRows(rawRows, strings(script.getDeclaredColumns()),
                visibleFieldKeys(meta), warningSet, script.getName(), extraAllowed, requireId);

        long resultTotal;
        String totalMode;
        if (memory) {
            if (rows.size() > maxRows) {
                throw new BusinessException(ERR_MEMORY_OVERFLOW,
                        "查询结果超过内存分页上限[" + maxRows + "]行，请缩小查询范围");
            }
            resultTotal = rows.size();
            totalMode = TOTAL_EXACT;
            int from = Math.max(0, (query.getPageNum() - 1) * query.getPageSize());
            int to = Math.min(rows.size(), from + query.getPageSize());
            rows = from >= rows.size() ? List.of() : List.copyOf(rows.subList(from, to));
        } else if (exactTotalRequired && total == null) {
            throw new BusinessException(ERR_QUERY_DENIED,
                    "查询脚本[" + script.getName() + "]声明了精确总数能力但未返回 total");
        } else if (total != null) {
            resultTotal = total;
            totalMode = TOTAL_EXACT;
        } else {
            resultTotal = (long) Math.max(0, query.getPageNum() - 1) * query.getPageSize() + rows.size();
            totalMode = TOTAL_UNKNOWN;
        }

        var result = new QueryScriptResult();
        result.setRows(rows);
        result.setTotal(resultTotal);
        result.setTotalMode(totalMode);
        result.setWarnings(new ArrayList<>(warningSet));
        result.setCostMs(costMs);
        result.setScriptVersion(script.getCurrentVersion());
        return result;
    }

    /**
     * 执行脚本并统一异常语义
     *
     * @param script 查询脚本
     * @param facade 只读门面
     * @param params 脚本参数
     * @return 脚本原始返回值
     */
    private Object run(BizQueryScriptDTO script, BizReadFacade facade, Map<String, Object> params) {
        var ctx = new HashMap<String, Object>();
        ctx.put("params", params);
        ctx.put("read", facade);
        ctx.put("log", log);
        try {
            return OpenloomScripts.evalQuery(ScriptScene.QUERY, buildCodeSpec(script.getContent()), ctx, script.getTimeout(),
                    ScriptIdentity.of("sys_biz_query_script", script.getId(), "content", script.getCurrentVersion()));
        } catch (ScriptTimeoutException e) {
            throw new BusinessException(ERR_QUERY_DENIED, "查询脚本[" + script.getName() + "]执行超时");
        } catch (ScriptSecurityException e) {
            throw new BusinessException(ERR_QUERY_DENIED,
                    "查询脚本[" + script.getName() + "]被沙箱拒绝: " + e.getMessage());
        } catch (BusinessException e) {
            throw e;
        } catch (Throwable e) {
            throw new BusinessException(ERR_QUERY_DENIED,
                    "查询脚本[" + script.getName() + "]执行失败: " + rootMessage(e));
        }
    }

    /**
     * 合并方案参数（默认值+请求值）与请求附加参数（分页查询与聚合查询共用同口径）
     *
     * @param plan          查询方案
     * @param requestParams 请求传入的参数值（可为空）
     * @return 脚本参数（方案声明的参数名 + 请求附加键）
     */
    private Map<String, Object> mergePlanParams(BizQueryPlanDTO plan, Map<String, Object> requestParams) {
        var params = new LinkedHashMap<String, Object>();
        if (plan.getParams() != null) {
            for (var def : plan.getParams()) {
                Object value = requestParams == null ? null : requestParams.get(def.getName());
                if (value == null) {
                    value = parseDefault(def);
                }
                denyIf(value == null && Boolean.TRUE.equals(def.getRequired()),
                        "查询参数[" + (def.getLabel() == null ? def.getName() : def.getLabel()) + "]不能为空");
                params.put(def.getName(), value);
            }
        }
        if (requestParams != null) {
            for (var entry : requestParams.entrySet()) {
                params.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        return params;
    }

    /**
     * 构建脚本参数：方案参数（默认值+请求值）、筛选/排序与模型编码
     *
     * @param plan      查询方案
     * @param query     分页请求
     * @param modelCode 主模型编码
     * @return 脚本参数
     */
    private Map<String, Object> buildParams(BizQueryPlanDTO plan, BizDataPageQuery query, String modelCode) {
        var params = mergePlanParams(plan, query.getParams());
        params.put("modelCode", modelCode);
        params.put("filters", toFilterMaps(query.getFilters()));
        params.put("orders", toOrderMaps(query.getOrders()));
        return params;
    }

    /**
     * 解析方案参数默认值（按声明类型转换）
     * <p>公开供导出链路复用：导出请求只带列表侧参数值，导出方案声明的默认值需在取数前补齐。</p>
     *
     * @param def 参数定义
     * @return 转换后的默认值；未配置时返回 null
     */
    public static Object parseDefault(BizQueryParamDef def) {
        var raw = def.getDefaultValue();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return switch (def.getType() == null ? "STRING" : def.getType()) {
                case "NUMBER" -> raw.contains(".") ? Double.parseDouble(raw) : Long.parseLong(raw);
                case "BOOLEAN" -> Boolean.valueOf(raw);
                default -> raw;
            };
        } catch (NumberFormatException e) {
            throw new BusinessException("查询参数[" + def.getName() + "]默认值[" + raw + "]不是合法数字");
        }
    }

    /**
     * 解析脚本可访问模型集合：脚本资源声明 ∩ 方案跨模型声明（主模型恒可读）
     *
     * @param plan        查询方案
     * @param script      查询脚本
     * @param primaryCode 主模型编码
     * @return 可访问模型编码集合
     */
    private static Set<String> resolveAllowedModels(BizQueryPlanDTO plan, BizQueryScriptDTO script, String primaryCode) {
        var allowed = new LinkedHashSet<String>();
        allowed.add(primaryCode);
        allowed.addAll(strings(script.getResources()));
        var planAllowed = plan.getAllowedModels();
        if (planAllowed != null && !planAllowed.isEmpty()) {
            var permitted = new HashSet<>(planAllowed);
            permitted.add(primaryCode);
            allowed.retainAll(permitted);
            allowed.add(primaryCode);
        }
        return allowed;
    }

    /**
     * 脚本类型与读场景一致性校验
     *
     * @param planScene   读场景
     * @param scriptScene 脚本类型
     */
    private static void assertScriptTypeMatches(String planScene, String scriptScene) {
        var expected = PLAN_SCENE_SCRIPT_TYPES.get(planScene);
        denyIf(expected != null && !expected.equals(scriptScene),
                "查询脚本类型[" + scriptScene + "]与读场景[" + planScene + "]不匹配");
    }

    /**
     * 取模型对脚本可见的字段键集合
     *
     * @param meta 模型元数据
     * @return 可见字段键集合
     */
    private static Set<String> visibleFieldKeys(ModelMeta meta) {
        var keys = new LinkedHashSet<String>();
        for (var field : meta.getFields()) {
            if (!com.openloom.core.domain.bizQuery.BizQueryConstants.READ_HIDDEN_COLUMNS.contains(field.getFieldKey())) {
                keys.add(field.getFieldKey());
            }
        }
        return keys;
    }

    /**
     * 解析脚本返回值中的数据行
     *
     * @param ret        脚本返回值
     * @param scriptName 脚本名称（错误提示）
     * @return 数据行列表
     */
    private static List<Map<String, Object>> extractRows(Object ret, String scriptName) {
        Object rowsObj = ret;
        if (ret instanceof Map<?, ?> map) {
            rowsObj = map.containsKey("rows") ? map.get("rows") : map.get("data");
        }
        if (rowsObj == null) {
            return List.of();
        }
        denyIf(!(rowsObj instanceof List<?>),
                "查询脚本[" + scriptName + "]返回值必须是 List<Map> 或包含 rows 的 Map");
        var list = (List<?>) rowsObj;
        var rows = new ArrayList<Map<String, Object>>(list.size());
        for (var item : list) {
            denyIf(!(item instanceof Map<?, ?>),
                    "查询脚本[" + scriptName + "]返回的数据行必须是 Map");
            var source = (Map<?, ?>) item;
            var row = new LinkedHashMap<String, Object>(source.size());
            for (var entry : source.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            rows.add(row);
        }
        return rows;
    }

    /**
     * 解析脚本返回的总数
     *
     * @param ret 脚本返回值
     * @return 总数；未返回时为 null
     */
    private static Long extractTotal(Object ret) {
        if (ret instanceof Map<?, ?> map && map.get("total") instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    /**
     * 解析脚本返回的聚合结果（不含 rows/data 的 Map）
     *
     * @param ret 脚本返回值
     * @return 聚合结果；非聚合形态时为 null
     */
    static Map<String, Object> extractAggregate(Object ret) {
        if (ret instanceof Map<?, ?> map && !map.containsKey("rows") && !map.containsKey("data")) {
            var aggregate = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                aggregate.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return aggregate;
        }
        return null;
    }

    /**
     * 校验聚合脚本返回值必须是聚合 Map（含 rows/data 或非 Map 一律拒绝）
     *
     * @param ret 脚本返回值
     * @return 聚合结果
     */
    static Map<String, Object> requireAggregate(Object ret) {
        var aggregate = extractAggregate(ret);
        denyIf(aggregate == null, "聚合脚本必须返回聚合 Map（不含 rows/data）");
        return aggregate;
    }

    /**
     * 结果列投影：声明列 ∩ 模型可见字段（id 恒保留）+ 场景附加列，多余列丢弃并告警
     *
     * @param rows            数据行
     * @param declaredColumns 声明列（为空时投影为模型可见字段）
     * @param modelFields     模型可见字段
     * @param warnings        告警收集器
     * @param scriptName      脚本名称
     * @param extraAllowed    场景附加列（如选择器的 label/value），不参与模型字段校验
     * @param requireId       是否要求每行带唯一标识
     * @return 投影后的数据行
     */
    static List<Map<String, Object>> projectRows(List<Map<String, Object>> rows, List<String> declaredColumns,
                                                 Set<String> modelFields, Set<String> warnings, String scriptName,
                                                 Set<String> extraAllowed, boolean requireId) {
        var allowed = new LinkedHashSet<String>();
        allowed.add(Entity.Fields.id);
        allowed.addAll(extraAllowed);
        if (declaredColumns == null || declaredColumns.isEmpty()) {
            allowed.addAll(modelFields);
        } else {
            for (var column : declaredColumns) {
                if (modelFields.contains(column) || extraAllowed.contains(column)) {
                    allowed.add(column);
                } else if (!Entity.Fields.id.equals(column)) {
                    warnings.add("声明列[" + column + "]不在模型字段中，已忽略");
                }
            }
        }
        var result = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            if (requireId) {
                denyIf(row.get(Entity.Fields.id) == null,
                        "查询脚本[" + scriptName + "]返回行缺少唯一标识[id]");
            }
            var projected = new LinkedHashMap<String, Object>(allowed.size());
            for (var column : allowed) {
                if (row.containsKey(column)) {
                    projected.put(column, row.get(column));
                }
            }
            for (var column : row.keySet()) {
                if (!allowed.contains(column)) {
                    warnings.add("返回列[" + column + "]未在声明列中，已丢弃");
                }
            }
            result.add(projected);
        }
        return result;
    }

    /**
     * 空安全字符串列表
     *
     * @param value 原始列表
     * @return 非 null 列表
     */
    private static List<String> strings(List<String> value) {
        return value == null ? List.of() : value;
    }

    /**
     * 把筛选条件转为脚本可读的 Map 列表（脚本不依赖内部 DTO 类型）
     *
     * @param filters 筛选条件
     * @return Map 列表
     */
    public static List<Map<String, Object>> toFilterMaps(List<BizDataFilter> filters) {
        if (filters == null || filters.isEmpty()) {
            return List.of();
        }
        var list = new ArrayList<Map<String, Object>>(filters.size());
        for (var filter : filters) {
            var item = new LinkedHashMap<String, Object>();
            item.put("field", filter.getField());
            item.put("op", filter.getOp() == null ? "eq" : filter.getOp().name());
            item.put("value", filter.getValue());
            item.put("value2", filter.getValue2());
            list.add(item);
        }
        return list;
    }

    /**
     * 把排序条件转为脚本可读的 Map 列表
     *
     * @param orders 排序条件
     * @return Map 列表
     */
    public static List<Map<String, Object>> toOrderMaps(List<BizDataOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return List.of();
        }
        var list = new ArrayList<Map<String, Object>>(orders.size());
        for (var order : orders) {
            var item = new LinkedHashMap<String, Object>();
            item.put("field", order.getField());
            item.put("dir", order.getDir());
            list.add(item);
        }
        return list;
    }

    /**
     * 去除注释（保留字符串/字符字面量，避免把参数名误判为注释）
     *
     * @param code 脚本源码
     * @return 去注释后的源码
     */
    private static String stripComments(String code) {
        var out = new StringBuilder(code.length());
        boolean lineComment = false;
        boolean blockComment = false;
        boolean inString = false;
        boolean inChar = false;
        boolean escaped = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                    out.append(c);
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && i + 1 < code.length() && code.charAt(i + 1) == '/') {
                    blockComment = false;
                    i++;
                }
                continue;
            }
            if (inString) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (c == '/' && i + 1 < code.length() && code.charAt(i + 1) == '/') {
                lineComment = true;
                i++;
                continue;
            }
            if (c == '/' && i + 1 < code.length() && code.charAt(i + 1) == '*') {
                blockComment = true;
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inChar = true;
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * 取异常根因消息（动态脚本异常常被包装多层）
     *
     * @param e 异常
     * @return 消息文本
     */
    private static String rootMessage(Throwable e) {
        var current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    /**
     * 断言条件为真，否则抛查询拒绝异常
     *
     * @param condition 条件
     * @param message   提示
     */
    private static void denyIf(boolean condition, String message) {
        if (condition) {
            throw new BusinessException(ERR_QUERY_DENIED, message);
        }
    }

    /**
     * 编译校验结果
     *
     * @param success 是否通过
     * @param message 失败原因（成功时为 null）
     */
    public record CompileCheckResult(boolean success, String message) {
    }

    /**
     * 脚本执行上下文（模型元数据、只读门面与能力声明）
     *
     * @param meta         模型元数据
     * @param facade       只读门面
     * @param declaredCaps 脚本声明的能力
     * @param requiredCaps 方案要求的能力
     */
    private record Execution(ModelMeta meta, BizReadFacade facade, List<String> declaredCaps,
                             List<String> requiredCaps) {
    }
}
