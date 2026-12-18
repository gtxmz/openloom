package com.openloom.core.service.impl.bizQuery;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_MEMORY_OVERFLOW;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_HOOK;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_MODEL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_SCRIPT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_EXPORT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出场景与分批写入的钉子：场景→脚本类型映射、查询方式→可用场景矩阵、行数上限中断边界。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryExportSceneTest {

    @Test
    void exportSceneMapsToExportScriptType() {
        //新增读场景必须同时登记脚本类型，否则脚本方式的导出方案保存时校验不到匹配项
        assertEquals(SCRIPT_EXPORT, BizQueryPlanService.SCENE_SCRIPT_TYPES.get(SCENE_EXPORT));
    }

    @Test
    void exportSceneIsAvailableForAllThreeModes() {
        //导出是独立读场景：模型直查、脚本、钩子三种取数方式都允许配置导出方案
        assertTrue(BizQueryPlanService.MODE_SCENES.get(MODE_MODEL).contains(SCENE_EXPORT));
        assertTrue(BizQueryPlanService.MODE_SCENES.get(MODE_SCRIPT).contains(SCENE_EXPORT));
        assertTrue(BizQueryPlanService.MODE_SCENES.get(MODE_HOOK).contains(SCENE_EXPORT));
    }

    @Test
    void exportSceneExcludesAggregate() {
        //导出不分页：聚合场景不能混用导出方案（选择器场景与导出无关，模型/脚本方式仍各自保留原场景矩阵）
        assertFalse(BizQueryPlanService.MODE_SCENES.get(MODE_MODEL).contains(SCENE_AGGREGATE));
        assertFalse(BizQueryPlanService.MODE_SCENES.get(MODE_HOOK).contains(SCENE_AGGREGATE));
    }

    @Test
    void rowCounterAllowsExactlyLimit() {
        var counter = new BizQueryService.ExportRowCounter(5);
        counter.add(3);
        //恰好等于上限仍然放行：上限是「最多导出 N 行」而非「少于 N 行」
        counter.add(2);
        assertEquals(5, counter.rows());
    }

    @Test
    void rowCounterFailsWhenExceedingLimit() {
        var counter = new BizQueryService.ExportRowCounter(5);
        counter.add(5);
        var ex = assertThrows(BusinessException.class, () -> counter.add(1));
        //超限立刻中断游标（不截断导出），错误码与提示固定，前端按 610 识别为导出超限
        assertEquals(ERR_MEMORY_OVERFLOW, ex.getCode());
        assertTrue(ex.getMsg().contains("超过上限[5]"));
    }

    @Test
    void rowCounterIgnoresEmptyBatch() {
        var counter = new BizQueryService.ExportRowCounter(1);
        //空批次（钩子过滤后可能整批剔除）不能误判超限
        counter.add(0);
        assertEquals(0, counter.rows());
    }
}
