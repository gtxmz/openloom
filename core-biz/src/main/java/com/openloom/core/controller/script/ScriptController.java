package com.openloom.core.controller.script;

import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.script.dto.ScriptViolationDTO;
import com.openloom.core.service.script.IScriptInspectService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 脚本管理：存量脚本沙箱合规巡检
 */
@Controller
@Mapping("/script")
@Valid
@XSlf4j
@Post
public class ScriptController {
    @Inject
    private IScriptInspectService scriptInspectService;

    /**
     * 巡检全部存量脚本的沙箱合规性（只编译不执行）
     *
     * @return 违规清单
     */
    @Mapping("/inspect")
    @SuperAdmin
    public List<ScriptViolationDTO> inspect() {
        return scriptInspectService.inspect();
    }
}
