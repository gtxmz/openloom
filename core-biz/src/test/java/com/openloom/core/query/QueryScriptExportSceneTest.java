package com.openloom.core.query;

import org.junit.jupiter.api.Test;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_EXPORT;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 导出脚本运行期场景映射的钉子：导出脚本方案在保存期与执行期必须认同一份映射表，
 * 任一处漏登记都会让导出方案保存成功但执行期报「脚本类型与读场景不匹配」。
 * <p>纯逻辑用例，不启动 Solon 容器。</p>
 */
class QueryScriptExportSceneTest {

    @Test
    void exportSceneExpectsExportScriptType() {
        assertEquals(SCRIPT_EXPORT, QueryScriptExecutor.PLAN_SCENE_SCRIPT_TYPES.get(SCENE_EXPORT));
    }
}
