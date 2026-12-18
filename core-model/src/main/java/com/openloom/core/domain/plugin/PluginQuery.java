package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 插件列表查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class PluginQuery extends Sort {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 名称模糊匹配
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String name;
    /**
     * 插件ID模糊匹配
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String pluginId;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private PluginStatus status;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enabled;
}
