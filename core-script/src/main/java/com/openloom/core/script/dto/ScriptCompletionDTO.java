package com.openloom.core.script.dto;

import lombok.Data;

/**
 * 脚本补全候选：仅包含真实符号，关键字与静态片段仍由前端内置提供器负责
 */
@Data
public class ScriptCompletionDTO {
    /**
     * 候选显示名
     */
    private String label;
    /**
     * 候选类型：variable / field / method / class / interface / enum
     */
    private String kind;
    /**
     * 候选详情（类型或方法签名）
     */
    private String detail;
    /**
     * 候选文档
     */
    private String documentation;
    /**
     * 插入文本
     */
    private String insertText;
    /**
     * 排序文本（前端按字典序排序）
     */
    private String sortText;
}
