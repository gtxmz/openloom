package com.openloom.core.service.script;

import com.openloom.core.script.dto.ScriptAnalyzeDTO;
import com.openloom.core.script.dto.ScriptAnalyzeResultDTO;

/**
 * 脚本静态分析服务：为脚本编辑器提供实时诊断与真实符号补全（只分析不执行）
 */
public interface IScriptAnalysisService {
    /**
     * 分析指定场景的脚本片段
     *
     * @param dto 分析请求（场景、内容、光标位置）
     * @return 分析结果；不支持或降级时返回空结果并标注降级原因
     */
    ScriptAnalyzeResultDTO analyze(ScriptAnalyzeDTO dto);
}
