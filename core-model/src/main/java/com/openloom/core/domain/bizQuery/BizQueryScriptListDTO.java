package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 查询脚本列表投影：只含实体列（不含脚本内容），供 select(本类.class) 整体映射。
 */
@Data
public class BizQueryScriptListDTO {
    /**
     * 主键
     */
    private Long id;
    /**
     * 所属业务ID
     */
    private Long businessId;
    /**
     * 脚本类型：QUERY_PAGE/QUERY_BY_IDS/LOOKUP/AGGREGATE/HOOK_BEFORE/HOOK_AFTER/CALC
     */
    private String scene;
    /**
     * 脚本名称（同类型内唯一）
     */
    private String name;
    /**
     * 脚本说明
     */
    private String description;
    /**
     * 执行超时（秒，空=按场景默认）
     */
    private Integer timeout;
    /**
     * 当前生效版本号（0 表示从未发布）
     */
    private Integer currentVersion;
    /**
     * 状态：DRAFT/PUBLISHED/DISABLED
     */
    private String status;
    /**
     * 修改时间
     */
    private LocalDateTime updateTime;
    /**
     * 修改人ID
     */
    private Long updateBy;
}
