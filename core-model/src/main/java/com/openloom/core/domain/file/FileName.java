package com.openloom.core.domain.file;

import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class FileName {
    private Long id;
    private String fileName;
    /**
     * 文件大小（字节）
     */
    private Long size;
    /**
     * 文件上传时间（秒传去重时为该文件首次上传时间）
     */
    private LocalDateTime createTime;
}
