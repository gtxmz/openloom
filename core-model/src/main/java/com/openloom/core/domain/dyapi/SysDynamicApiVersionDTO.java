package com.openloom.core.domain.dyapi;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * {@link SysDynamicApiVersionEntity}
 */
@Data
public class SysDynamicApiVersionDTO {
    protected Long id;
    /**
     * 所属动态API ID
     */
    private Long apiId;
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 发布人ID
     */
    private Long createBy;
    /**
     * 发布人姓名（查询时回填）
     */
    private String createByName;
    /**
     * 发布时间
     */
    private LocalDateTime createTime;
}
