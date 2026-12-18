package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * MCP 密钥列表查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class McpKeyQuery extends SortPageInfo {
    /**
     * 密钥名称（模糊）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String name;
    /**
     * 归属账号关键字（账号或姓名模糊，联表条件由服务层手工拼接）
     */
    private String user;
    /**
     * 是否启用
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
}