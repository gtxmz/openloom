package com.openloom.core.service.impl.bizModule;

import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.constant.CacheKey;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizModule.SysBizModuleDTO;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.role.RoleBizPermNodeDTO;
import com.openloom.core.service.bizModule.IBizModelService;
import org.junit.jupiter.api.Test;
import org.noear.solon.data.annotation.Transaction;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizModule.BizModelService;
import com.openloom.core.kernel.base.TreeEntity;

/**
 * 业务模块取消树形层级（改为平铺列表）的防回潮钉子。
 *
 * <p>本类钉住三件事：</p>
 * <ul>
 *     <li>实体退出树族：{@link SysBizModuleEntity} 直接继承 {@link Entity}，不再有 parentId/ancestors 字段；</li>
 *     <li>DTO 与角色权限节点不再携带层级字段（parentId/children），接口只剩平铺方法；</li>
 *     <li>模块列表缓存换到新 key（旧树缓存天然隔离），且“按模块查业务”的缓存 key 同步更换——
 *         旧值是按模块含子孙的超集，沿用旧 key 会把超集结果当成“仅本模块”返回。</li>
 * </ul>
 */
class BizModuleFlatTest {

    /**
     * 模块实体必须直接继承 Entity：若有人改回 TreeEntity，建表会重新带出 parent_id/ancestors
     */
    @Test
    void moduleEntityIsFlat() {
        assertEquals(Entity.class, SysBizModuleEntity.class.getSuperclass(), "模块实体必须直接继承 Entity（已取消层级）");
        assertThrows(NoSuchFieldException.class, () -> SysBizModuleEntity.class.getDeclaredField("parentId"));
        assertThrows(NoSuchFieldException.class, () -> SysBizModuleEntity.class.getDeclaredField("ancestors"));
        var fields = fieldNames(SysBizModuleEntity.class);
        assertTrue(fields.containsAll(Set.of("name", "sort", "system")), "模块自身字段不得丢失");
        assertThrows(NoSuchFieldException.class, () -> SysBizModuleEntity.class.getDeclaredField("enable"),
                "模块 enable 已删除（前端无入口、后端无有效读取）");
    }

    /**
     * DTO 与角色业务权限节点不得再暴露层级字段，避免前端又被带成树形
     */
    @Test
    void dtosCarryNoHierarchy() {
        var moduleDtoFields = fieldNames(SysBizModuleDTO.class);
        assertFalse(moduleDtoFields.contains("parentId"), "模块DTO不应再有 parentId");
        assertFalse(moduleDtoFields.contains("children"), "模块DTO不应再有 children");
        assertTrue(moduleDtoFields.containsAll(Set.of("id", "name", "sort", "system")));

        var permNodeFields = fieldNames(RoleBizPermNodeDTO.class);
        assertFalse(permNodeFields.contains("children"), "角色业务权限节点不应再有 children");
        assertTrue(permNodeFields.containsAll(Set.of("id", "name", "businesses")));
    }

    /**
     * 模块列表与业务列表缓存必须换新 key：旧 key 的存量值可能是树形/含子孙口径，换 key 天然隔离
     */
    @Test
    void cacheKeysAreRenamedForFlatSemantics() {
        assertEquals("sys_cache:biz_module:all", CacheKey.BIZ_MODULE_ALL);
        assertEquals("sys_cache:business:list:", CacheKey.BUSINESS);
    }

    /**
     * getModelList 的缓存注解与平铺接口契约；旧树方法不得回归（前后端同批部署，不做兼容）
     */
    @Test
    void moduleListIsFlatAndCached() throws Exception {
        var method = BizModelService.class.getMethod("getModelList");
        var cache = method.getAnnotation(Cache.class);
        assertNotNull(cache, "模块列表必须走缓存");
        assertEquals(CacheKey.BIZ_MODULE_ALL, cache.key());
        assertEquals(CacheKey.BIZ_MODEL_TAG, cache.tags());

        assertDoesNotThrow(() -> IBizModelService.class.getMethod("getModelList"));
        assertDoesNotThrow(() -> IBizModelService.class.getMethod("getModelBusinessList"));
        assertThrows(NoSuchMethodException.class, () -> IBizModelService.class.getMethod("getModelTree"));
        assertThrows(NoSuchMethodException.class, () -> IBizModelService.class.getMethod("getModelBusinessTree"));
    }

    /**
     * 删除业务必须事务 + 失效业务缓存：引用校验、角色权限清理、主行逻辑删除需同生共死，
     * 否则可能出现「权限行已清但业务还在」的半写状态
     */
    @Test
    void businessDeleteStaysTransactionalAndInvalidatesCache() throws Exception {
        var method = BizModelService.class.getMethod("deleteBusiness", Long.class);
        assertNotNull(method.getAnnotation(Transaction.class), "deleteBusiness 缺事务：权限清理与主行删除可能半写");
        var cacheRemove = method.getAnnotation(CacheRemove.class);
        assertNotNull(cacheRemove, "deleteBusiness 缺 @CacheRemove：业务列表缓存将陈旧");
        assertEquals(CacheKey.BUSINESS_TAG, cacheRemove.tags());
    }

    /**
     * 删除业务必须留业务日志：删除是不可逆操作，事后追责/回溯依赖 sys_log
     */
    @Test
    void businessDeleteIsLogged() throws Exception {
        var log = com.openloom.core.controller.bizModule.BizModuleController.class
                .getMethod("deleteBusiness", Long.class)
                .getAnnotation(com.openloom.common.annotation.Log.class);
        assertNotNull(log, "deleteBusiness 缺 @Log：删除业务不会留下业务日志");
        assertEquals(com.openloom.common.domain.common.BusinessType.DELETE, log.businessType());
    }

    /**
     * declared 字段名集合（含继承之外的本类字段）
     *
     * @param type 目标类型
     * @return 字段名集合
     */
    private static Set<String> fieldNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields()).map(Field::getName).collect(Collectors.toSet());
    }
}
