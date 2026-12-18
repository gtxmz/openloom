package com.openloom.core.domain.bizCalc;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 试算快照（缓存值，用于提交时比对试算值与最终重算值）。
 *
 * <p>缓存键为试算令牌（{@code CacheKey.CALC_TRIAL + token}），10 分钟过期；
 * 读取侧按 JSON 反序列化还原，本类须保持 JSON 可往返。</p>
 */
@Data
public class BizCalcTrialSnapshot {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 业务数据行ID（新增态为空）
     */
    private Long recordId;
    /**
     * 试算结果（字段键 → 归一化值）
     */
    private Map<String, Object> values = new LinkedHashMap<>();
    /**
     * 已确认放行的字段键（差异确认后携带；这些字段再次变化按最终值落库，不再拦截）
     */
    private Set<String> confirmed = new LinkedHashSet<>();
}
