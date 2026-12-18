package com.openloom.core.service.impl.bizDesign;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.impl.flow.FlowScriptAssistant;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 业务设计脚本执行器（sys_biz_script）：按业务+事件加载启用脚本并依序求值。
 * <p>触发方与时机：{@code BizDataService.save}（发起新增提交，beforeSubmit 在 insert 前 / afterSave 在方法末尾）、
 * {@code FlowEngineService.submit}（退回重提交，beforeSubmit 在表单回存前）、
 * {@code FlowEngineService.saveFormDataWithFields}（办理同意/暂存/重提交实际写库后触发 afterSave）、
 * {@code FlowEngineService.enterTask}（任务节点执行节点勾选的 taskNode 脚本：业务行回存前，data 可写随回存生效）；
 * 引擎内部写库不触发 beforeSubmit/afterSave（防脚本写库→钩子→再写循环）。</p>
 * <p>afterSave 为旁路事件：忽略异常强制生效（保存时强制落 true，运行时再按事件兜底、不看存量值）。</p>
 * <p><b>边界：本类不加 @Transaction，脚本随调用方事务内执行；db 是完整句柄，脚本可直写任意表、
 * 绕白名单/审计/CAS——ignoreException=false 的脚本异常会传播并令主流程整体回滚（脚本直写一并回滚），
 * ignoreException=true 的脚本异常仅记日志跳过，其内已执行的直写随调用方事务正常提交、无法自动回滚。</b></p>
 */
@Component
@XSlf4j
public class BizScriptExecutor {
    @Inject
    private FlowScriptAssistant flowScriptAssistant;
    @Inject
    private IBizDesignService bizDesignService;

    /**
     * 构建业务脚本的代码声明：显式声明脚本可用的上下文变量集（与执行时 scriptCtx 注入的键完全一致）。
     * 保存校验（compile）与执行（eval）共用同一声明——校验口径对齐执行口径，且不依赖运行时值类型
     * 推导（instanceId/nodeId 等可为 null，按值推导会触发 NPE）。
     *
     * @param content 脚本内容（JAVA 代码）
     * @return 带 9 个上下文参数声明的代码声明
     */
    public static CodeSpec buildScriptCodeSpec(String content) {
        return new CodeSpec(content).parameters(
                new ParamSpec("businessId", Long.class),
                new ParamSpec("modelId", Long.class),
                new ParamSpec("dataId", Long.class),
                new ParamSpec("instanceId", Long.class),
                new ParamSpec("nodeId", String.class),
                new ParamSpec("data", Map.class),
                new ParamSpec("db", EasyEntityQuery.class),
                new ParamSpec("log", Logger.class),
                new ParamSpec("flowScriptAssistant", FlowScriptAssistant.class));
    }

    /**
     * 执行指定业务的脚本（上下文键与 FlowEngineService.buildScriptContext 完全一致）：
     * businessId/modelId/dataId/instanceId/nodeId/data（业务行，可写性由调用方决定：beforeSubmit 传可写
     * map 随主流程落库，afterSave 传副本即只读快照）/db（EasyEntityQuery）/log/flowScriptAssistant。
     * 多脚本按创建顺序（id 升序）逐个执行；无启用脚本时直接返回。
     *
     * @param businessId 业务ID
     * @param event      触发事件（BizDesignFieldConstants.EVENT_*）
     * @param modelId    数据模型ID（可为null）
     * @param dataId     业务数据行ID（发起场景在 beforeSubmit 时已生成）
     * @param instanceId 流程实例ID（发起 beforeSubmit 时为null）
     * @param nodeId     流程节点ID（仅流程场景有值）
     * @param data       业务行数据（非null；beforeSubmit 的修改随主流程落库/回存生效）
     */
    public void runScripts(Long businessId, String event, Long modelId, Long dataId, Long instanceId,
                           String nodeId, Map<String, Object> data) {
        var db = DbUtils.getEasyEntityQuery();
        var scripts = bizDesignService.getScriptList(businessId).stream()
                .filter(t -> event.equals(t.getEvent()) && Boolean.TRUE.equals(t.getEnable()))
                .toList();
        if (scripts.isEmpty()) {
            return;
        }
        var scriptCtx = new HashMap<String, Object>();
        scriptCtx.put("businessId", businessId);
        scriptCtx.put("modelId", modelId);
        scriptCtx.put("dataId", dataId);
        scriptCtx.put("instanceId", instanceId);
        scriptCtx.put("nodeId", nodeId);
        scriptCtx.put("data", data);
        scriptCtx.put("db", db);
        scriptCtx.put("log", log);
        scriptCtx.put("flowScriptAssistant", flowScriptAssistant);
        for (var script : scripts) {
            try {
                OpenloomScripts.eval(ScriptScene.BIZ, buildScriptCodeSpec(script.getContent()), scriptCtx, script.getTimeout(),
                        ScriptIdentity.of("sys_biz_script", script.getId(), "content"));
            } catch (Exception e) {
                if (Boolean.TRUE.equals(script.getIgnoreException()) || BizDesignFieldConstants.EVENT_AFTER_SAVE.equals(script.getEvent())) {
                    log.error("业务脚本执行异常(已忽略): businessId[{}]脚本[{}]", businessId, script.getName(), e);
                    continue;
                }
                throw new BusinessException("业务脚本[" + script.getName() + "]执行失败: " + e.getMessage());
            }
        }
    }

    /**
     * 执行任务节点勾选的业务脚本（触发事件=taskNode）：按勾选顺序逐个校验并求值——脚本须在本业务脚本清单中
     * 存在、启用且触发事件仍为 taskNode，否则抛出 BusinessException 提示重新选择；
     * ignoreException=true 的脚本异常仅记日志跳过，其余异常传播给调用方
     * （enterTask 对 BusinessException 直接透传，令事务整体回滚）。
     *
     * @param scriptIds  节点勾选的脚本ID列表（非空）
     * @param businessId 业务ID
     * @param modelId    数据模型ID
     * @param dataId     业务数据行ID
     * @param instanceId 流程实例ID
     * @param nodeId     任务节点ID
     * @param data       业务行数据（可写，修改随调用方回存生效）
     */
    public void runTaskScripts(List<Long> scriptIds, Long businessId, Long modelId, Long dataId,
                               Long instanceId, String nodeId, Map<String, Object> data) {
        var db = DbUtils.getEasyEntityQuery();
        var scripts = bizDesignService.getScriptList(businessId);
        var scriptCtx = new HashMap<String, Object>();
        scriptCtx.put("businessId", businessId);
        scriptCtx.put("modelId", modelId);
        scriptCtx.put("dataId", dataId);
        scriptCtx.put("instanceId", instanceId);
        scriptCtx.put("nodeId", nodeId);
        scriptCtx.put("data", data);
        scriptCtx.put("db", db);
        scriptCtx.put("log", log);
        scriptCtx.put("flowScriptAssistant", flowScriptAssistant);
        for (var scriptId : scriptIds) {
            var script = scripts.stream().filter(s -> scriptId.equals(s.getId())).findFirst().orElse(null);
            if (script == null) {
                throw new BusinessException("任务节点脚本[" + scriptId + "]不存在，请重新选择");
            }
            if (!Boolean.TRUE.equals(script.getEnable())) {
                throw new BusinessException("任务节点脚本[" + script.getName() + "]未启用，请重新选择");
            }
            if (!BizDesignFieldConstants.EVENT_TASK_NODE.equals(script.getEvent())) {
                throw new BusinessException("任务节点脚本[" + script.getName() + "]触发事件已变更，请重新选择");
            }
            try {
                OpenloomScripts.eval(ScriptScene.BIZ, buildScriptCodeSpec(script.getContent()), scriptCtx, script.getTimeout(),
                        ScriptIdentity.of("sys_biz_script", script.getId(), "content"));
            } catch (Exception e) {
                if (Boolean.TRUE.equals(script.getIgnoreException())) {
                    log.error("任务节点脚本执行异常(已忽略): scriptId[{}]脚本[{}]", scriptId, script.getName(), e);
                    continue;
                }
                throw new BusinessException("业务脚本[" + script.getName() + "]执行失败: " + e.getMessage());
            }
        }
    }
}
