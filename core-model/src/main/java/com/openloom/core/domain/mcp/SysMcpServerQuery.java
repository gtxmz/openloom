package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.EQUAL;
import static com.easy.query.core.annotation.EasyWhereCondition.Condition.LIKE;

/**
 * MCP 服务列表查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysMcpServerQuery extends SortPageInfo {
    /**
     * 服务键（模糊）
     */
    @EasyWhereCondition(type = LIKE)
    private String serverKey;
    /**
     * 服务名称（模糊）
     */
    @EasyWhereCondition(type = LIKE)
    private String name;
    /**
     * 是否启用
     */
    @EasyWhereCondition(type = EQUAL)
    private Boolean enable;
    /**
     * 是否对内供给平台 AI
     */
    @EasyWhereCondition(type = EQUAL)
    private Boolean aiEnabled;
}