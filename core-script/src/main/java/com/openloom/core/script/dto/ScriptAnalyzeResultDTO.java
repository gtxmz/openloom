package com.openloom.core.script.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 脚本静态分析结果
 */
@Data
public class ScriptAnalyzeResultDTO {
    /**
     * 诊断清单（行列号已映射回用户脚本原文）
     */
    private List<ScriptDiagnosticDTO> diagnostics = new ArrayList<>();
    /**
     * 补全候选（仅 includeCompletions 为 true 时有值）
     */
    private List<ScriptCompletionDTO> completions = new ArrayList<>();
    /**
     * 降级原因：为空表示分析完整；否则为 CLASSPATH / TIMEOUT / BUSY / TOO_LARGE / UNSUPPORTED
     */
    private String degraded;
    /**
     * 分析耗时（毫秒）
     */
    private Long costMs;
}
