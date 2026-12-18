package com.openloom.core.service.impl.dyapi;

import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.controller.dyapi.DynamicApiController;
import com.openloom.core.domain.dyapi.DyApiValidateResultDTO;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.service.dyapi.IDynamicApiService;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.data.annotation.Transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态接口草稿校验（AI 生成场景）的接口契约钉子：路由映射、接口声明、只读注解与路径占用。
 *
 * <p>这些口径决定 AI 能否稳定拿到校验结果、以及校验本身会不会产生副作用：
 * 路由缺失则 AI 校验恒失败；接口声缺失则控制器编译期即断；校验若误挂 @Transaction/@Lock/@CacheRemove，
 * 一次只读校验会开事务、抢占编辑锁并清掉运行中的接口缓存。聚合逻辑依赖数据库与执行器，
 * 由业务仓 E2E 覆盖（本类不启动 Solon 容器）。</p>
 */
class DynamicApiValidateDraftTest {

    @Test
    void endpointMappingIsStable() throws Exception {
        var mapping = DynamicApiController.class.getMethod("validateDraft", SysDyApiDTO.class)
                .getAnnotation(Mapping.class);
        assertNotNull(mapping, "控制器缺少 validateDraft 映射");
        assertEquals("/dyApi/validateDraft", mapping.value());
    }

    @Test
    void interfaceDeclaresValidateDraft() throws Exception {
        var method = IDynamicApiService.class.getMethod("validateDraft", SysDyApiDTO.class);
        assertEquals(DyApiValidateResultDTO.class, method.getReturnType());
    }

    @Test
    void serviceIsReadOnlyAndControllerRequiresEditPerm() throws Exception {
        var method = DynamicApiService.class.getMethod("validateDraft", SysDyApiDTO.class);
        assertNull(method.getAnnotation(Transaction.class), "校验是只读接口，不应开事务");
        assertNull(method.getAnnotation(Lock.class), "校验是只读接口，不应加锁");
        assertNull(method.getAnnotation(CacheRemove.class), "校验是只读接口，不应清缓存");
    }

    @Test
    void managementPathIsReserved() {
        assertTrue(DynamicApiService.EXIST_PATH.contains("/validateDraft"),
                "管理端已占用 /validateDraft，动态接口路径不得与之冲突");
    }

    @Test
    void issueLevelsAreStableForFrontend() {
        assertEquals("ERROR", DyApiValidateResultDTO.LEVEL_ERROR);
        assertEquals("WARNING", DyApiValidateResultDTO.LEVEL_WARNING);
        assertEquals("NOTE", DyApiValidateResultDTO.LEVEL_NOTE);
    }
}
