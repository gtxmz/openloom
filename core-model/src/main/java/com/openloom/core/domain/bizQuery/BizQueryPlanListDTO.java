package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 查询方案列表投影：只含实体列，供 select(本类.class) 整体映射。
 */
@Data
public class BizQueryPlanListDTO {
    /**
     * 主键
     */
    private Long id;
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 读场景
     */
    private String scene;
    /**
     * 方案名称
     */
    private String name;
    /**
     * 查询方式
     */
    private String mode;
    /**
     * 绑定的查询脚本ID
     */
    private Long scriptId;
    /**
     * 查询前钩子脚本ID
     */
    private Long beforeHookId;
    /**
     * 查询后钩子脚本ID
     */
    private Long afterHookId;
    /**
     * 分页策略
     */
    private String pagingMode;
    /**
     * 内存分页最大行数
     */
    private Integer maxRows;
    /**
     * 选项数据格式：FLAT 平面/TREE 层级（空按 FLAT）
     */
    private String optionFormat;
    /**
     * 选项加载方式：PAGED 分页/FULL 全量/LAZY 逐级（空按 PAGED）
     */
    private String optionLoadMode;
    /**
     * 排序号
     */
    private Integer sort;
    /**
     * 是否启用
     */
    private Boolean enabled;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;
    /**
     * 修改时间
     */
    private LocalDateTime updateTime;
}
