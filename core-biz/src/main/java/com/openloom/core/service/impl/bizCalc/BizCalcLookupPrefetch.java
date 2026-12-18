package com.openloom.core.service.impl.bizCalc;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizCalc.BizCalcFieldDef;
import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataFilterOp;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.service.bizData.IBizDataService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读时计算「关联取值」的页级预取：同一页按引用模型+匹配字段聚合一次 in 查询，
 * 避免每行一字段一条 SELECT；无法安全预取（值过多或结果疑似截断）时整组回退逐行查询
 */
final class BizCalcLookupPrefetch implements AutoCloseable {

    /** 单组预取的最大匹配值个数，超出回退逐行 */
    private static final int MAX_VALUES = 256;
    /** 单次 in 查询的最大返回行数；达到该值认为疑似截断，回退逐行 */
    private static final int MAX_ROWS = 2000;
    private static final ThreadLocal<BizCalcLookupPrefetch> CURRENT = new ThreadLocal<>();

    private final Map<String, Hit> hits = new HashMap<>();

    private BizCalcLookupPrefetch() {
    }

    /**
     * 打开一次页级预取并设为当前线程上下文：调用方用 try-with-resources 保证关闭后清理
     *
     * @param defs      本页读时计算定义
     * @param rows      本页数据行
     * @param dataService 只读行查询服务
     * @return 预取上下文
     */
    static BizCalcLookupPrefetch open(List<BizCalcFieldDef> defs, List<Map<String, Object>> rows,
                                      IBizDataService dataService) {

        var prefetch = new BizCalcLookupPrefetch();
        CURRENT.set(prefetch);
        prefetch.load(defs, rows, dataService);
        return prefetch;
    }

    /**
     * 查预取结果
     *
     * @return 预取命中项；当前线程无预取或该值未预取时返回 null（调用方回退逐行查询）
     */
    static Hit lookup(Long refModelId, String refMatchField, Object value) {

        var current = CURRENT.get();
        return current == null ? null : current.hits.get(key(refModelId, refMatchField, value));
    }

    @Override
    public void close() {

        CURRENT.remove();
    }

    private void load(List<BizCalcFieldDef> defs, List<Map<String, Object>> rows, IBizDataService dataService) {

        for (var def : defs) {
            var config = def.config();
            if (!BizQueryConstants.CALC_LOOKUP.equalsIgnoreCase(def.calcType()) || config == null
                    || config.getRefModelId() == null || config.getRefMatchField() == null
                    || config.getMatchField() == null) {
                continue;
            }
            var originals = new LinkedHashMap<String, Object>();
            for (var row : rows) {
                if (row == null) {
                    continue;
                }
                var local = row.get(config.getMatchField());
                if (isEmptyValue(local)) {
                    continue;
                }
                originals.putIfAbsent(String.valueOf(local), local);
                if (originals.size() > MAX_VALUES) {
                    break;
                }
            }
            if (originals.isEmpty() || originals.size() > MAX_VALUES) {
                continue;
            }
            var filter = new BizDataFilter();
            filter.setField(config.getRefMatchField());
            filter.setOp(BizDataFilterOp.in);
            filter.setValue(new ArrayList<>(originals.values()));
            var refRows = dataService.readRows(config.getRefModelId(), List.of(filter), null, 0, MAX_ROWS);
            if (refRows.size() >= MAX_ROWS) {
                //疑似截断无法确认每组行数，整组放弃预取
                continue;
            }
            var grouped = new HashMap<String, List<Map<String, Object>>>();
            for (var refRow : refRows) {
                grouped.computeIfAbsent(String.valueOf(refRow.get(config.getRefMatchField())), k -> new ArrayList<>())
                        .add(refRow);
            }
            for (var entry : originals.entrySet()) {
                var matched = grouped.getOrDefault(entry.getKey(), List.of());
                var hitKey = key(config.getRefModelId(), config.getRefMatchField(), entry.getValue());
                hits.put(hitKey, matched.size() > 1 ? Hit.MULTI
                        : new Hit(matched.isEmpty() ? null : matched.getFirst(), false));
            }
        }
    }

    private static String key(Long refModelId, String refMatchField, Object value) {

        return refModelId + "|" + refMatchField + "|" + value;
    }

    private static boolean isEmptyValue(Object value) {

        return value == null || (value instanceof CharSequence cs && cs.toString().isBlank());
    }

    /** 单个匹配值的预取结果：命中行（null=未命中）或「命中多行」标记 */
    record Hit(Map<String, Object> row, boolean multiHit) {

        static final Hit MULTI = new Hit(null, true);

        Object value(String valueField, String refMatchField, Object local) {

            if (multiHit) {
                throw new ArgumentException("关联取值命中多行（匹配字段[" + refMatchField + "]=[" + local + "]），请改用唯一字段匹配");
            }
            return row == null ? null : row.get(valueField);
        }
    }
}
