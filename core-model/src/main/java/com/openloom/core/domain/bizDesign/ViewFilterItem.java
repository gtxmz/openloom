package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 视图分支过滤条件叶子项。
 * <p>JSON 形态与前端 ConditionGroupEditor 的 ConditionItem 逐字一致（fieldKey/operator/valueType/value），
 * 属前后端孪生契约，不得单端改名。</p>
 * <p>视图场景下 {@link #fieldKey} 存放的是分支源表的物理列名（而非主表 fieldKey）。</p>
 */
@Data
public class ViewFilterItem {
    /**
     * 参与判断的源表列名
     */
    private String fieldKey;
    /**
     * 条件算子，沿用前端 ConditionOperator 词汇：eq/ne/like/notLike/gt/ge/lt/le/in/notIn/between/isNull/isNotNull
     */
    private String operator;
    /**
     * 条件值来源：CONST 常量（缺省）/ FIELD 与另一源表列比较
     */
    private String valueType;
    /**
     * CONST：单值 / 数组（in、notIn）/ 两元素数组（between）；FIELD：目标源表列名
     */
    private Object value;
}
