package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 视图分支过滤条件组（AND/OR 嵌套）。
 * <p>JSON 形态与前端 ConditionGroupEditor 的 ConditionGroup 逐字一致（logic/items/groups），
 * 属前后端孪生契约，不得单端改名；不直接引用 flow 域的 FlowNodeProps.ConditionGroup，避免 bizDesign 依赖 flow 域。</p>
 */
@Data
public class ViewFilterGroup {
    /**
     * 组内逻辑：AND 全部命中（缺省）/ OR 任一命中
     */
    private String logic;
    /**
     * 叶子条件清单
     */
    private List<ViewFilterItem> items;
    /**
     * 嵌套子条件组
     */
    private List<ViewFilterGroup> groups;
}
