package com.openloom.core.domain.log;

import lombok.Data;

/**
 * 日志正文文件的清理结果
 */
@Data
public class LogPayloadCleanDTO {
    /**
     * 删除的文件数
     */
    private Integer files;
    /**
     * 释放的字节数
     */
    private Long bytes;
    /**
     * 格式化后的释放大小，形如 12.3MB
     */
    private String size;
}
