package com.openloom.core.domain.schema;

import lombok.Data;

/**
 * 被跳过的差异项（重扫后结构已变化或已被修复，未执行）
 */
@Data
public class SchemaSkippedItemDTO {
    /**
     * 差异项结构指纹
     */
    private String key;
    /**
     * 对象名
     */
    private String objectName;
    /**
     * 跳过原因
     */
    private String reason;
}
