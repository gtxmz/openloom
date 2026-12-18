package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.constant.CacheKey;
import com.openloom.core.domain.bizDesign.SysBizScriptDTO;
import com.openloom.core.domain.bizDesign.SysBizWorkflowDTO;
import org.junit.jupiter.api.Test;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.service.impl.bizDesign.BizDesignService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.impl.flow.FlowEngineService;

/**
 * 引擎热路径缓存消费的防漂移钉子：工作流实体行与业务脚本清单的读缓存注解 + 设计侧失效钩子矩阵。
 *
 * <p>背景：工作流实体行收敛到 {@code BizDesignService.getWorkflowById}（FlowEngineService 发起/子流程启动、
 * BizDataService 标题/关联/已发布定义读取消费）、脚本清单收敛到 {@code BizDesignService.getScriptList}
 * （BizScriptExecutor 保存/办理/任务节点执行消费）。两者都是缓存读，一旦失效钩子被改动
 * （发布/回滚/删除工作流漏 tag、脚本保存/删除漏 tag），引擎会按旧配置执行——工作流可发起未发布版本、
 * 脚本按旧内容/旧启用态运行。注解挂在实现类方法上（Solon 对实现类生成代理），故从实现类取。</p>
 */
class BizWorkflowScriptCacheTest {

    /**
     * 工作流行缓存注解：key 前缀与 tag。key 以 workflowId 开头拼 :row 后缀（与版本定义键
     * {@code ${workflowId}:version:${version}} 同段位、不撞业务列表键），tags 必须站 BIZ_WORKFLOW_TAG。
     */
    @Test
    void workflowRowCacheCarriesRowKeyAndWorkflowTag() throws Exception {
        var getWorkflowById = BizDesignService.class.getMethod("getWorkflowById", Long.class)
                .getAnnotation(Cache.class);
        assertNotNull(getWorkflowById, "getWorkflowById 缺少 @Cache：引擎侧将回落裸查");
        assertEquals(CacheKey.BIZ_WORKFLOW + "${workflowId}:row", getWorkflowById.key());
        assertTrue(tagsOf(getWorkflowById.tags()).contains(CacheKey.BIZ_WORKFLOW_TAG),
                "getWorkflowById 的 tags 缺 BIZ_WORKFLOW_TAG，工作流变更后引擎将按旧行执行");
    }

    /**
     * 工作流行写入侧失效矩阵：新增/修改、发布、回滚、删除四处写方法必须清 BIZ_WORKFLOW_TAG，
     * 任何一处漏掉，getWorkflowById 缓存都会在对应操作后保持陈旧（发布后仍视为未发布/版本号旧值）。
     */
    @Test
    void workflowWriteMethodsInvalidateWorkflowTag() throws Exception {
        assertTrue(tagsOf(cacheRemoveOf("addOrUpdateWorkflow", SysBizWorkflowDTO.class).tags())
                        .contains(CacheKey.BIZ_WORKFLOW_TAG),
                "addOrUpdateWorkflow tags 缺 BIZ_WORKFLOW_TAG：改工作流后行缓存陈旧");
        assertTrue(tagsOf(cacheRemoveOf("publishWorkflow", Long.class, String.class, String.class).tags())
                        .contains(CacheKey.BIZ_WORKFLOW_TAG),
                "publishWorkflow tags 缺 BIZ_WORKFLOW_TAG：发布后发起入口仍按旧发布态校验");
        assertTrue(tagsOf(cacheRemoveOf("rollbackWorkflow", Long.class, Integer.class).tags())
                        .contains(CacheKey.BIZ_WORKFLOW_TAG),
                "rollbackWorkflow tags 缺 BIZ_WORKFLOW_TAG：回滚后行缓存陈旧");
        assertTrue(tagsOf(cacheRemoveOf("deleteWorkflow", Long.class).tags())
                        .contains(CacheKey.BIZ_WORKFLOW_TAG),
                "deleteWorkflow tags 缺 BIZ_WORKFLOW_TAG：删除后行缓存残留");
    }

    /**
     * 脚本清单缓存注解：key 前缀与 tag。BizScriptExecutor 两个执行入口全部消费该缓存，
     * 清单内容（content/enable/event/timeout）必须随 BIZ_SCRIPT_TAG 失效。
     */
    @Test
    void scriptListCacheCarriesBusinessKeyAndScriptTag() throws Exception {
        var getScriptList = BizDesignService.class.getMethod("getScriptList", Long.class)
                .getAnnotation(Cache.class);
        assertNotNull(getScriptList, "getScriptList 缺少 @Cache：脚本执行将回落裸查");
        assertEquals(CacheKey.BIZ_SCRIPT + "${businessId}", getScriptList.key());
        assertTrue(tagsOf(getScriptList.tags()).contains(CacheKey.BIZ_SCRIPT_TAG),
                "getScriptList 的 tags 缺 BIZ_SCRIPT_TAG，脚本变更后执行仍按旧内容/旧启用态");
    }

    /**
     * 脚本写入侧失效矩阵：保存（新增/修改）与删除两处写方法必须清 BIZ_SCRIPT_TAG——
     * 脚本执行器已不再逐次查库，漏 tag 即按旧脚本执行。
     */
    @Test
    void scriptWriteMethodsInvalidateScriptTag() throws Exception {
        assertTrue(tagsOf(cacheRemoveOf("addOrUpdateScript", SysBizScriptDTO.class).tags())
                        .contains(CacheKey.BIZ_SCRIPT_TAG),
                "addOrUpdateScript tags 缺 BIZ_SCRIPT_TAG：脚本保存后执行器仍跑旧内容");
        assertTrue(tagsOf(cacheRemoveOf("deleteScript", Long.class).tags())
                        .contains(CacheKey.BIZ_SCRIPT_TAG),
                "deleteScript tags 缺 BIZ_SCRIPT_TAG：删除后脚本清单缓存残留");
    }

    // ===================== 辅助 =====================

    private static CacheRemove cacheRemoveOf(String name, Class<?>... params) throws Exception {
        var method = BizDesignService.class.getMethod(name, params);
        var anno = method.getAnnotation(CacheRemove.class);
        assertNotNull(anno, name + " 缺少 @CacheRemove：写入将不清对应缓存");
        return anno;
    }

    private static Set<String> tagsOf(String tags) {
        return Arrays.stream(tags.split(",")).map(String::trim).collect(Collectors.toSet());
    }
}
