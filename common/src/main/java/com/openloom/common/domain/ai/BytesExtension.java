package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class BytesExtension {
    /**
     * 文件内容
     */
    private byte[] bytes;
    /**
     * 文件后缀（docx、xlsx、jpg、png等等）
     */
    private String extension;
}
