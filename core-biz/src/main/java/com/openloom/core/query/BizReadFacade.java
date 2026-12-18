package com.openloom.core.query;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataFilterOp;
import com.openloom.core.domain.bizData.BizDataOrder;
import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 查询脚本只读门面：查询脚本唯一的取数入口。
 * <p>
 * 安全边界：
 * <ul>
 * <li>模型白名单：只能读取脚本资源声明（{@code resources}）与方案允许模型（{@code allowed_models}）交集中的模型，
 * 主模型恒可读；未声明的模型调用抛 {@link BizQueryConstants#ERR_QUERY_DENIED}；</li>
 * <li>租户与逻辑删除：统一委托 {@link IBizDataService#readRows}，自动追加 deleted=false 与公司隔离；</li>
 * <li>字段白名单：只返回模型字段列，屏蔽 deleted/comp_id/version/sort_no/create_ip/update_ip；</li>
 * <li>外部只读模型：本期脚本不可访问（走平台专用只读通道）。</li>
 * </ul>
 * 门面实例按脚本执行构建，内部缓存模型与元数据解析结果；不暴露任何写方法。
 */
@XSlf4j
public final class BizReadFacade {
    /**
     * 按标识批量取数的单次分片大小
     */
    private static final int IDS_CHUNK = 500;
    /**
     * 单次按标识取数的ID上限
     */
    private static final int IDS_MAX = BizQueryConstants.HARD_MAX_ROWS;
    /**
     * 脚本分页页码上限（与列表接口同口径，防止深 offset）
     */
    private static final int MAX_PAGE_NUM = 1000;
    /**
     * 脚本分页单页行数上限（与列表接口同口径）
     */
    private static final int MAX_PAGE_SIZE = 500;

    /**
     * 数据读取服务
     */
    private final IBizDataService dataService;
    /**
     * 模型元数据服务
     */
    private final BizModelMetaService metaService;
    /**
     * 主模型编码（恒可读）
     */
    private final String primaryModelCode;
    /**
     * 允许访问的模型编码集合
     */
    private final Set<String> allowedModelCodes;
    /**
     * 本次执行内的模型解析缓存
     */
    private final Map<String, SysBizDataModelEntity> modelCache = new HashMap<>();
    /**
     * 本次执行内的可见列缓存
     */
    private final Map<Long, Set<String>> visibleColumnsCache = new HashMap<>();

    /**
     * 构造只读门面
     *
     * @param dataService       数据读取服务
     * @param metaService       模型元数据服务
     * @param primaryModelCode  主模型编码（恒可读）
     * @param allowedModelCodes 允许访问的模型编码集合（与主模型合并）
     */
    public BizReadFacade(IBizDataService dataService, BizModelMetaService metaService,
                         String primaryModelCode, Set<String> allowedModelCodes) {
        this.dataService = dataService;
        this.metaService = metaService;
        this.primaryModelCode = primaryModelCode;
        Set<String> allowed = new HashSet<>();
        if (primaryModelCode != null && !primaryModelCode.isEmpty()) {
            allowed.add(primaryModelCode);
        }
        if (allowedModelCodes != null) {
            allowed.addAll(allowedModelCodes);
        }
        this.allowedModelCodes = Set.copyOf(allowed);
    }

    /**
     * 按唯一标识读取单行
     *
     * @param modelCode 模型编码（物理表名）
     * @param id        数据行ID
     * @return 数据行；不存在时返回 null
     */
    public Map<String, Object> row(String modelCode, Long id) {
        if (id == null) {
            return null;
        }
        var model = resolveModel(modelCode);
        var filter = new BizDataFilter();
        filter.setField(Entity.Fields.id);
        filter.setOp(BizDataFilterOp.eq);
        filter.setValue(id);
        var rows = dataService.readRows(model.getId(), List.of(filter), null, 0, 1);
        if (rows.isEmpty()) {
            return null;
        }
        return project(model.getId(), rows.get(0));
    }

    /**
     * 按唯一标识批量读取
     *
     * @param modelCode 模型编码
     * @param ids       数据行ID集合（空集合返回空列表；单次上限为全局硬上限，按500分片查询）
     * @return 数据行列表
     */
    public List<Map<String, Object>> rows(String modelCode, List<Long> ids) {
        var model = resolveModel(modelCode);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        var distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return List.of();
        }
        AssertUtils.isTrue(distinctIds.size() <= IDS_MAX,
                "单次按标识取数不能超过" + IDS_MAX + "条");
        var result = new ArrayList<Map<String, Object>>(distinctIds.size());
        var visible = visibleColumns(model.getId());
        for (var chunk : ListUtils.splitList(distinctIds, IDS_CHUNK)) {
            var filter = new BizDataFilter();
            filter.setField(Entity.Fields.id);
            filter.setOp(BizDataFilterOp.in);
            filter.setValue(chunk);
            var rows = dataService.readRows(model.getId(), List.of(filter), null, 0, chunk.size());
            for (var row : rows) {
                result.add(project(row, visible));
            }
        }
        return result;
    }

    /**
     * 按脚本上下文分页取数（脚本最常用的单模型兜底通道）
     * <p>从 {@code params} 读取 {@code pageNum/pageSize/filters/orders}，
     * 返回 {@code {rows, total}}；筛选/排序项的键与脚本参数中的同名结构一致（field/op/value/value2 与 field/dir）。</p>
     *
     * @param modelCode 模型编码
     * @param params    脚本参数上下文
     * @return 含 rows 与 total 的结果 Map
     */
    public Map<String, Object> page(String modelCode, Map<String, Object> params) {
        var spec = specOf(params);
        var result = new LinkedHashMap<String, Object>(2);
        result.put("rows", query(modelCode, spec));
        result.put("total", count(modelCode, spec));
        return result;
    }

    /**
     * 按条件查询数据行
     *
     * @param modelCode 模型编码
     * @param spec      查询规格（可为 null，表示无条件下按id倒序取硬上限行数）
     * @return 数据行列表
     */
    public List<Map<String, Object>> query(String modelCode, BizReadQuerySpec spec) {
        var model = resolveModel(modelCode);
        var rows = dataService.readRows(model.getId(),
                spec == null ? null : spec.getFilters(),
                spec == null ? null : spec.getOrders(),
                spec == null ? null : spec.getOffset(),
                spec == null ? null : spec.getLimit());
        var visible = visibleColumns(model.getId());
        var result = new ArrayList<Map<String, Object>>(rows.size());
        for (var row : rows) {
            result.add(project(row, visible));
        }
        return result;
    }

    /**
     * 按条件统计行数
     *
     * @param modelCode 模型编码
     * @param spec      查询规格（可为 null，表示无条件下统计）
     * @return 命中行数
     */
    public long count(String modelCode, BizReadQuerySpec spec) {
        var model = resolveModel(modelCode);
        return dataService.countRows(model.getId(), spec == null ? null : spec.getFilters());
    }

    /**
     * 把脚本参数中的分页/筛选/排序结构转换为查询规格
     *
     * @param params 脚本参数上下文（可为 null）
     * @return 查询规格
     */
    private static BizReadQuerySpec specOf(Map<String, Object> params) {
        var spec = new BizReadQuerySpec();
        //脚本分页与列表接口同口径限深：pageNum 上限 1000、pageSize 上限 500（超出按上限截断），
        //避免脚本用超大页码造出千万级 OFFSET 或一次拉满整表
        int pageNum = Math.min(Math.max(1, intOf(params == null ? null : params.get("pageNum"), 1)), MAX_PAGE_NUM);
        int pageSize = Math.min(Math.max(1, intOf(params == null ? null : params.get("pageSize"), 20)), MAX_PAGE_SIZE);
        spec.setOffset((pageNum - 1) * pageSize);
        spec.setLimit(pageSize);
        spec.setFilters(filtersOf(params == null ? null : params.get("filters")));
        spec.setOrders(ordersOf(params == null ? null : params.get("orders")));
        return spec;
    }

    /**
     * 解析整型参数
     *
     * @param value        原始值
     * @param defaultValue 缺省值
     * @return 整型值
     */
    private static int intOf(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /**
     * 解析脚本传入的筛选结构（{@code [{field, op, value, value2}]}）
     *
     * @param value 原始值
     * @return 筛选条件列表
     */
    private static List<BizDataFilter> filtersOf(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        var filters = new ArrayList<BizDataFilter>(list.size());
        for (var item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            var filter = new BizDataFilter();
            filter.setField(stringOf(map.get("field")));
            filter.setOp(filterOpOf(stringOf(map.get("op"))));
            filter.setValue(map.get("value"));
            filter.setValue2(map.get("value2"));
            filters.add(filter);
        }
        return filters.isEmpty() ? null : filters;
    }

    /**
     * 解析脚本传入的排序结构（{@code [{field, dir}]}）
     *
     * @param value 原始值
     * @return 排序条件列表
     */
    private static List<BizDataOrder> ordersOf(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        var orders = new ArrayList<BizDataOrder>(list.size());
        for (var item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            var order = new BizDataOrder();
            order.setField(stringOf(map.get("field")));
            order.setDir("desc".equalsIgnoreCase(stringOf(map.get("dir"))) ? "desc" : "asc");
            orders.add(order);
        }
        return orders.isEmpty() ? null : orders;
    }

    /**
     * 解析筛选算子（未知算子显式拒绝，避免静默按错误条件取数）
     *
     * @param op 算子名
     * @return 筛选算子
     */
    private static BizDataFilterOp filterOpOf(String op) {
        if (op == null || op.isBlank()) {
            return BizDataFilterOp.eq;
        }
        try {
            return BizDataFilterOp.valueOf(op);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(BizQueryConstants.ERR_QUERY_DENIED,
                    "不支持的筛选算子[" + op + "]");
        }
    }

    /**
     * 空安全字符串转换
     *
     * @param value 原始值
     * @return 字符串；null 时返回 null
     */
    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 解析模型并校验访问白名单
     *
     * @param modelCode 模型编码
     * @return 模型实体
     * @throws BusinessException 未声明、模型不存在或为外部只读模型时
     */
    private SysBizDataModelEntity resolveModel(String modelCode) {
        if (modelCode == null || modelCode.isEmpty()) {
            throw new BusinessException(BizQueryConstants.ERR_QUERY_DENIED, "模型编码不能为空");
        }
        if (!allowedModelCodes.contains(modelCode)) {
            //审计：脚本越权访问未声明模型
            log.warn("[CROSS-MODEL-ACCESS] primary={}, target={}, allowed={}",
                    primaryModelCode, modelCode, allowedModelCodes);
            throw new BusinessException(BizQueryConstants.ERR_QUERY_DENIED,
                    "查询脚本未声明模型[" + modelCode + "]，跨模型访问需在脚本的可访问模型清单中声明");
        }
        var cached = modelCache.get(modelCode);
        if (cached != null) {
            return cached;
        }
        var model = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelEntity.class)
                .where(m -> m.code().eq(modelCode))
                .firstOrNull();
        if (model == null) {
            throw new BusinessException(404, "数据模型[" + modelCode + "]不存在");
        }
        if (BizQueryConstants.STORAGE_EXTERNAL.equals(model.getStorageType())) {
            throw new BusinessException(BizQueryConstants.ERR_QUERY_DENIED,
                    "外部只读模型[" + modelCode + "]当前不支持查询脚本访问");
        }
        modelCache.put(modelCode, model);
        return model;
    }

    /**
     * 取模型对脚本可见的列集合（模型字段列，屏蔽内部状态列）
     *
     * @param modelId 模型ID
     * @return 可见列集合
     */
    private Set<String> visibleColumns(Long modelId) {
        return visibleColumnsCache.computeIfAbsent(modelId, id -> {
            ModelMeta meta = metaService.getMeta(id);
            AssertUtils.notNull(meta, "数据模型ID[" + id + "]不存在");
            var columns = new LinkedHashSet<String>();
            columns.add(Entity.Fields.id);
            for (var field : meta.getFields()) {
                if (!BizQueryConstants.READ_HIDDEN_COLUMNS.contains(field.getFieldKey())) {
                    columns.add(field.getFieldKey());
                }
            }
            return Set.copyOf(columns);
        });
    }

    /**
     * 单行投影
     *
     * @param modelId 模型ID
     * @param row     原始行
     * @return 可见列组成的新行
     */
    private Map<String, Object> project(Long modelId, Map<String, Object> row) {
        return project(row, visibleColumns(modelId));
    }

    /**
     * 单行投影
     *
     * @param row     原始行
     * @param visible 可见列集合
     * @return 可见列组成的新行
     */
    private static Map<String, Object> project(Map<String, Object> row, Set<String> visible) {
        var projected = new LinkedHashMap<String, Object>(visible.size());
        for (var column : visible) {
            if (row.containsKey(column)) {
                projected.put(column, row.get(column));
            }
        }
        return projected;
    }
}
