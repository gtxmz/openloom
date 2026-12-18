package com.openloom.core.controller.script;

import com.openloom.core.script.dto.ScriptAnalyzeDTO;
import com.openloom.core.script.dto.ScriptAnalyzeResultDTO;
import com.openloom.core.service.script.IScriptAnalysisService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

/**
 * 脚本静态分析入口：为脚本编辑器提供实时诊断与真实符号补全
 */
@Controller
@Mapping("/script")
@Valid
@XSlf4j
@Post
public class ScriptAnalysisController {
    @Inject
    private IScriptAnalysisService scriptAnalysisService;

    /**
     * 分析脚本片段（只解析与语义分析，不执行、不落字节码）
     *
     * @param dto 场景、内容与光标位置
     * @return 诊断与补全候选
     */
    @Mapping("/analyze")
    public ScriptAnalyzeResultDTO analyze(ScriptAnalyzeDTO dto) {
        return scriptAnalysisService.analyze(dto);
    }
}
