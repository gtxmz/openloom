package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 查询脚本版本行：供发布历史列表与回滚预览使用（content 为版本快照）。
 */
@Data
public class BizQueryScriptVersionDTO {
    /**
     * 版本行主键
     */
    private Long id;
    /**
     * 所属脚本ID
     */
    private Long scriptId;
    /**
     * 版本号
     */
    private Integer version;
    /**
     * 编译状态
     */
    private String compileStatus;
    /**
     * 编译信息
     */
    private String compileMsg;
    /**
     * 发布时间
     */
    private LocalDateTime publishTime;
    /**
     * 发布人ID
     */
    private Long publishBy;
    /**
     * 发布人姓名（展示用，非实体列）
     */
    private String publishByName;
    /**
     * 脚本内容快照（回滚预览只读展示）
     */
    private String content;
}
