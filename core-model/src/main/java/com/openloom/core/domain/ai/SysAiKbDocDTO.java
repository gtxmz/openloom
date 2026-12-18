package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库文档出参
 */
@Data
public class SysAiKbDocDTO {
    /**
     * 文档id
     */
    private Long id;
    /**
     * 所属知识库id
     */
    private Long kbId;
    /**
     * 原始文件名
     */
    private String fileName;
    /**
     * 扩展名（小写，不含点）
     */
    private String ext;
    /**
     * 文件大小（字节）
     */
    private Long size;
    /**
     * 编码状态（PENDING=待编码，ENCODING=编码中，READY=完成，FAILED=失败）
     */
    private AiDocStatusEnum status;
    /**
     * 分块数量
     */
    private Integer chunkCount;
    /**
     * 抽取图片数量
     */
    private Integer imageCount;
    /**
     * 失败原因（status=FAILED时）
     */
    private String errorMsg;
    /**
     * 上传时间
     */
    private LocalDateTime createTime;
}
