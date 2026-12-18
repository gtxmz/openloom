package com.openloom.core.domain.mcp;

import lombok.Data;

/**
 * MCP 密钥保存结果：新建时携带明文密钥（仅此一次），编辑时只有ID
 */
@Data
public class McpKeySaveResult {
    /**
     * 密钥ID
     */
    private Long id;
    /**
     * 密钥明文（仅新建返回）
     */
    private String accessKey;
}