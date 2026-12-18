package com.openloom.core.script.dto;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 脚本静态分析请求：场景标识、脚本内容与光标位置
 */
@Data
public class ScriptAnalyzeDTO {
    /**
     * 场景标识（见 ScriptAnalysisProfiles，如 BIZ）
     */
    @NotNull(message = "场景不能为空")
    private String scene;
    /**
     * 脚本内容（源码片段）
     */
    @NotNull(message = "脚本内容不能为空")
    private String content;
    /**
     * 光标行号（1 基，与 Monaco 一致）；为空表示只做诊断
     */
    private Integer cursorLine;
    /**
     * 光标列号（1 基，UTF-16 单元，与 Monaco 一致）
     */
    private Integer cursorColumn;
    /**
     * 是否返回补全候选；诊断请求可传 false
     */
    private Boolean includeCompletions;
}
