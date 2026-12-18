package com.openloom.core.domain.task;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * {@link SysTaskVersionEntity}
 */
@Data
public class SysTaskVersionDTO {
    protected Long id;
    /**
     * 所属任务ID
     */
    private Long taskId;
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 该版本的脚本内容
     */
    private String script;
    /**
     * 保存人ID
     */
    private Long createBy;
    /**
     * 保存人姓名（查询时回填）
     */
    private String createByName;
    /**
     * 保存时间
     */
    private LocalDateTime createTime;
}
