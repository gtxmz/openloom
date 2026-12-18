package com.openloom.core.domain.onlineComp;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.EQUAL;
import static com.easy.query.core.annotation.EasyWhereCondition.Condition.LIKE;

/**
 * 在线组件列表查询 DTO
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysOnlineCompListDTO extends Sort {
    /**
     * 主键 ID
     */
    private Long id;
    /**
     * 组件编码（模糊查询）
     */
    @EasyWhereCondition(type = LIKE)
    private String code;
    /**
     * 组件名称（模糊查询）
     */
    @EasyWhereCondition(type = LIKE)
    private String name;
    /**
     * 组件图标
     */
    private String icon;
    /**
     * 物料分组名称
     */
    @EasyWhereCondition(type = EQUAL)
    private String groupName;
    /**
     * 组件说明
     */
    private String description;
    /**
     * 发布状态
     */
    @EasyWhereCondition(type = EQUAL)
    private OnlineCompStatus status;
    /**
     * 当前发布版本号
     */
    private Integer version;
    /**
     * 是否启用
     */
    @EasyWhereCondition(type = EQUAL)
    private Boolean enable;
    /**
     * 排序
     */
    private Integer sort;
    /**
     * 适用平台（pc / mobile / all）
     */
    @EasyWhereCondition(type = EQUAL)
    private String platform;
    /**
     * 历史最大版本号（只读，用于计算 latestVersion）
     */
    private Integer maxVersion;
    /**
     * 草稿保存时间（非空即存在未发布草稿）
     */
    private LocalDateTime draftUpdateTime;
    /**
     * 是否存在未发布草稿（派生值，查询后回填）
     */
    private Boolean hasDraft;
    /**
     * 最新版本号（派生值，查询后回填）
     */
    private Integer latestVersion;
    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
