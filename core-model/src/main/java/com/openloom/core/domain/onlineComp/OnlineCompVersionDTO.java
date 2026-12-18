package com.openloom.core.domain.onlineComp;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 在线组件版本列表 DTO（不含源码与产物正文）
 *
 */
@Data
public class OnlineCompVersionDTO {
    /**
     * 版本行主键 ID
     */
    private Long id;
    /**
     * 所属在线组件ID
     */
    private Long compId;
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 该版本的双端产物合并哈希（供版本对比快速判断是否同版）
     */
    private String artifactHash;
    /**
     * 该版本产物对应的编译器版本
     */
    private String compilerVersion;
    /**
     * 发布人ID
     */
    private Long createBy;
    /**
     * 发布人姓名（查询后回填）
     */
    private String createByName;
    /**
     * 发布时间
     */
    private LocalDateTime createTime;
}
