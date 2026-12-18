package com.openloom.core.script.dto;

import lombok.Data;

/**
 * 脚本诊断项：行列号均已映射回用户脚本原文
 */
@Data
public class ScriptDiagnosticDTO {
    /**
     * 起始行号（1 基）
     */
    private Integer startLine;
    /**
     * 起始列号（1 基）
     */
    private Integer startColumn;
    /**
     * 结束行号（1 基）
     */
    private Integer endLine;
    /**
     * 结束列号（1 基）
     */
    private Integer endColumn;
    /**
     * 严重级别：ERROR / WARNING
     */
    private String severity;
    /**
     * 诊断消息
     */
    private String message;
    /**
     * 编译器诊断编码
     */
    private String code;
}
