package com.openloom.core.service.script;

import com.openloom.core.script.dto.ScriptViolationDTO;

import java.util.List;

/**
 * 存量脚本巡检服务：扫描平台全部脚本来源，输出沙箱违规与编译失败清单
 */
public interface IScriptInspectService {
    /**
     * 巡检平台全部存量脚本的沙箱合规性（只编译不执行）
     *
     * @return 违规清单（来源表/记录ID/名称/脚本字段/违规原因）
     */
    List<ScriptViolationDTO> inspect();
}
