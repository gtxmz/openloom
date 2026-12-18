package com.openloom.core.domain.dypage;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * {@link SysDynamicPageVersionEntity}
 */
@Data
public class SysDynamicPageVersionDTO {
    protected Long id;
    /**
     * 所属动态页面ID
     */
    private Long pageId;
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
