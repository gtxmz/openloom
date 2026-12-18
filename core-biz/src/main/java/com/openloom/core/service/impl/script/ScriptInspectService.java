package com.openloom.core.service.impl.script;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.bizDesign.SysBizScriptEntity;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.script.dto.ScriptViolationDTO;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.service.script.IScriptInspectService;
import com.openloom.core.utils.DbUtils;
import org.noear.liquor.eval.CodeSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.openloom.core.service.impl.api.ApiConfigService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.impl.config.ConfigService;
import com.openloom.core.service.impl.dyapi.DynamicApiService;
import com.openloom.core.service.impl.task.TaskService;

/**
 * 存量脚本巡检服务：扫描平台全部脚本来源（业务脚本/动态接口/接口配置/定时任务/配置项校验），
 * 逐条按对应运行声明集走沙箱编译（只编译不执行），输出沙箱违规与编译失败清单，供人工改造；
 * 与保存/执行时的实时报错共同构成存量脚本的合规双轨。
 */
@Component
public class ScriptInspectService implements IScriptInspectService {
    @Inject
    private DynamicApiService dynamicApiService;
    @Inject
    private ApiConfigService apiConfigService;

    @Override
    public List<ScriptViolationDTO> inspect() {
        var violations = new ArrayList<ScriptViolationDTO>();
        inspectBizScripts(violations);
        inspectDynamicApis(violations);
        inspectApiConfigs(violations);
        inspectTasks(violations);
        inspectConfigs(violations);
        return violations;
    }

    /**
     * 巡检业务脚本（sys_biz_script.content）
     *
     * @param violations 违规清单（收集器）
     */
    private void inspectBizScripts(List<ScriptViolationDTO> violations) {
        var db = DbUtils.getEasyEntityQuery();
        for (var script : db.queryable(SysBizScriptEntity.class).orderBy(t -> t.id().asc()).toList()) {
            if (StringUtils.isEmpty(script.getContent())) {
                continue;
            }
            check(violations, "sys_biz_script", script.getId(), script.getName(), "content",
                    () -> OpenloomScripts.compile(BizScriptExecutor.buildScriptCodeSpec(script.getContent())));
        }
    }

    /**
     * 巡检动态接口脚本（sys_dynamic_api.script）
     *
     * @param violations 违规清单（收集器）
     */
    private void inspectDynamicApis(List<ScriptViolationDTO> violations) {
        var db = DbUtils.getEasyEntityQuery();
        for (var api : db.queryable(SysDyApiEntity.class).orderBy(t -> t.id().asc()).toList()) {
            if (StringUtils.isEmpty(api.getScript())) {
                continue;
            }
            check(violations, "sys_dynamic_api", api.getId(), api.getName(), "script",
                    () -> OpenloomScripts.compileDynamicApi(dynamicApiService.getCodeSpecByScript(api.getScript())));
        }
    }

    /**
     * 巡检接口配置的请求脚本与结果分析器（sys_api_config.script/result_analyzer）；
     * 接口配置按租户隔离，巡检须跨租户扫描全部记录
     *
     * @param violations 违规清单（收集器）
     */
    private void inspectApiConfigs(List<ScriptViolationDTO> violations) {
        var db = DbUtils.getEasyEntityQuery();
        var list = db.queryable(SysApiConfigEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .orderBy(t -> t.id().asc())
                .toList();
        for (var config : list) {
            if (StringUtils.isNotEmpty(config.getScript())) {
                var script = config.getScript();
                var codeSpec = apiConfigService.getRequestCodeSpec(script);
                check(violations, "sys_api_config", config.getId(), config.getCode(), "script",
                        () -> compileByShape(script, codeSpec));
            }
            if (StringUtils.isNotEmpty(config.getResultAnalyzer())) {
                var analyzer = config.getResultAnalyzer();
                var codeSpec = apiConfigService.getResponseCodeSpec(analyzer);
                check(violations, "sys_api_config", config.getId(), config.getCode(), "resultAnalyzer",
                        () -> compileByShape(analyzer, codeSpec));
            }
        }
    }

    /**
     * 巡检定时任务脚本（sys_task.script）
     *
     * @param violations 违规清单（收集器）
     */
    private void inspectTasks(List<ScriptViolationDTO> violations) {
        var db = DbUtils.getEasyEntityQuery();
        for (var task : db.queryable(SysTaskEntity.class).orderBy(t -> t.id().asc()).toList()) {
            if (StringUtils.isEmpty(task.getScript())) {
                continue;
            }
            check(violations, "sys_task", task.getId(), task.getName(), "script",
                    () -> OpenloomScripts.compile(TaskService.buildTaskCodeSpec(task.getScript())));
        }
    }

    /**
     * 巡检配置项校验脚本（sys_config.validate）；单行校验规则走 SnEL 解释器（非 Liquor 脚本），不在巡检范围
     *
     * @param violations 违规清单（收集器）
     */
    private void inspectConfigs(List<ScriptViolationDTO> violations) {
        var db = DbUtils.getEasyEntityQuery();
        for (var config : db.queryable(SysConfigEntity.class).orderBy(t -> t.id().asc()).toList()) {
            var validate = config.getValidate();
            if (StringUtils.isEmpty(validate) || !validate.contains("\n")) {
                continue;
            }
            check(violations, "sys_config", config.getId(), config.getKey(), "validate",
                    () -> OpenloomScripts.compile(ConfigService.buildValidateCodeSpec(validate)));
        }
    }

    /**
     * 按行形状走与保存校验一致的编译路径：多行走脚本编译、单行走表达式编译
     *
     * @param content  脚本内容
     * @param codeSpec 代码声明
     */
    private static void compileByShape(String content, CodeSpec codeSpec) {
        if (content.contains("\n")) {
            OpenloomScripts.compile(codeSpec);
        } else {
            OpenloomScripts.compileExpression(codeSpec);
        }
    }

    /**
     * 对单条脚本执行沙箱编译，编译失败时记录违规项（任一异常不中断整体巡检）
     *
     * @param violations    违规清单（收集器）
     * @param source        来源表名
     * @param recordId      记录ID
     * @param name          记录名称（脚本名/接口名/接口编码/任务名/配置键）
     * @param field         违规脚本字段（content/script/resultAnalyzer/validate）
     * @param compileAction 沙箱编译动作
     */
    private void check(List<ScriptViolationDTO> violations, String source, Long recordId, String name,
                       String field, Runnable compileAction) {
        try {
            compileAction.run();
        } catch (Throwable e) {
            var root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            var violation = new ScriptViolationDTO();
            violation.setSource(source);
            violation.setRecordId(recordId);
            violation.setName(name);
            violation.setField(field);
            violation.setReason(root.getMessage() == null ? root.getClass().getName() : root.getMessage());
            violations.add(violation);
        }
    }
}
