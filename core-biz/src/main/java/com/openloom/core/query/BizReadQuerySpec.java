package com.openloom.core.query;

import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataOrder;
import lombok.Data;

import java.util.List;

/**
 * 查询脚本只读取数规格：过滤、排序与分页窗口。
 * <p>脚本通过 {@link BizReadFacade#query(String, BizReadQuerySpec)} 使用；
 * 列名会经过模型字段白名单校验，limit 受全局硬上限约束。</p>
 */
@Data
public class BizReadQuerySpec {
    /**
     * 筛选条件（字段须为模型已存在的列）
     */
    private List<BizDataFilter> filters;
    /**
     * 排序条件（字段须为模型已存在的列）
     */
    private List<BizDataOrder> orders;
    /**
     * 偏移量（空或负数按0）
     */
    private Integer offset;
    /**
     * 最大行数（空或非正数按全局硬上限）
     */
    private Integer limit;
}
