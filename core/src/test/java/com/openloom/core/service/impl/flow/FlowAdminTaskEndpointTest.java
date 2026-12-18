package com.openloom.core.service.impl.flow;

import com.openloom.common.annotation.Lock;
import com.openloom.common.annotation.Log;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.controller.flow.FlowController;
import com.openloom.core.domain.flow.FlowAdminTaskPageQuery;
import com.openloom.core.domain.flow.FlowAdminTransferDTO;
import com.openloom.core.domain.flow.FlowInstancePageQuery;
import com.openloom.core.domain.flow.FlowTaskPageQuery;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Size;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.flow.FlowEngineService;

/**
 * 流程干预「待办管理」接口的防漂移钉子：路由/超管/操作日志/DTO 校验/事务与锁反射钉死。
 *
 * <p>背景：管理端按人查待办与批量转办是超管专属能力，权限注解缺失即越权暴露；
 * adminTransfer 顶层不得加 @Transaction/@Lock——跨实例整批会一损俱损，锁粒度必须落在
 * adminTransferInstance 的实例级（@Lock ${instanceId} + @Transaction）。无需数据库与容器。</p>
 */
class FlowAdminTaskEndpointTest {

    /**
     * 控制器类级路由与全 POST 约定：两端点映射路径钉死
     */
    @Test
    void controllerRoutesPinned() throws Exception {
        var classMapping = FlowController.class.getAnnotation(Mapping.class);
        assertNotNull(classMapping, "FlowController 缺少类级 @Mapping");
        assertEquals("/flow", classMapping.value());
        assertNotNull(FlowController.class.getAnnotation(Post.class), "类级 @Post 缺失");

        assertEquals("/adminTaskPage", mappingOf(FlowController.class.getMethod("adminTaskPage", FlowAdminTaskPageQuery.class)));
        assertEquals("/adminTransfer", mappingOf(FlowController.class.getMethod("adminTransfer", FlowAdminTransferDTO.class)));
    }

    /**
     * 超管专属：两端点均须 @SuperAdmin（前端页签隐藏只是体验，后端才是防线）
     */
    @Test
    void endpointsSuperAdminOnly() throws Exception {
        assertNotNull(FlowController.class.getMethod("adminTaskPage", FlowAdminTaskPageQuery.class)
                .getAnnotation(SuperAdmin.class), "adminTaskPage 缺少 @SuperAdmin");
        assertNotNull(FlowController.class.getMethod("adminTransfer", FlowAdminTransferDTO.class)
                .getAnnotation(SuperAdmin.class), "adminTransfer 缺少 @SuperAdmin");
    }

    /**
     * 转办留痕：模块「流程干预」、UPDATE 类型；查询端点不留操作日志
     */
    @Test
    void adminTransferLogged() throws Exception {
        var method = FlowController.class.getMethod("adminTransfer", FlowAdminTransferDTO.class);
        var log = method.getAnnotation(Log.class);
        assertNotNull(log, "adminTransfer 缺少 @Log：管理员转办将无接口审计");
        assertEquals("流程干预", log.module());
        assertEquals(BusinessType.UPDATE, log.businessType());
        assertNull(FlowController.class.getMethod("adminTaskPage", FlowAdminTaskPageQuery.class)
                .getAnnotation(Log.class), "adminTaskPage 为查询端点，不应有 @Log");
    }

    /**
     * 查询 DTO 校验：分页参数必传，与既有分页接口口径一致
     */
    @Test
    void adminTaskPageQueryValidationPinned() throws Exception {
        assertNotNull(field(FlowAdminTaskPageQuery.class, "pageNum").getAnnotation(NotNull.class));
        assertNotNull(field(FlowAdminTaskPageQuery.class, "pageSize").getAnnotation(NotNull.class));
        //与我的待办共用：新增字段不得反向影响原查询契约
        assertNotNull(field(FlowTaskPageQuery.class, "pageNum").getAnnotation(NotNull.class));
    }

    /**
     * 转办 DTO 校验：任务非空、单批上限与 Size 值一致、目标人必传
     */
    @Test
    void adminTransferDtoValidationPinned() throws Exception {
        assertNotNull(field(FlowAdminTransferDTO.class, "taskIds").getAnnotation(NotEmpty.class),
                "taskIds 缺少 @NotEmpty：空批次会静默成功");
        var size = field(FlowAdminTransferDTO.class, "taskIds").getAnnotation(Size.class);
        assertNotNull(size, "taskIds 缺少 @Size 上限");
        assertEquals(200, size.max(), "单批上限变更须同步前端与批量拆分口径");
        assertNotNull(field(FlowAdminTransferDTO.class, "targetUserId").getAnnotation(NotNull.class),
                "targetUserId 缺少 @NotNull");
    }

    /**
     * 业务筛选双通道：干预页/待办页跨模块多选走 businessIds 集合，单值 businessId 保留给我的请求与详情页
     */
    @Test
    void businessIdsFilterPinned() throws Exception {
        assertEquals("java.util.List<java.lang.Long>",
                field(FlowInstancePageQuery.class, "businessIds").getGenericType().getTypeName());
        assertEquals("java.util.List<java.lang.Long>",
                field(FlowAdminTaskPageQuery.class, "businessIds").getGenericType().getTypeName());
        assertNotNull(field(FlowInstancePageQuery.class, "businessId"),
                "businessId 被我的请求/详情页复用，不得删除");
        assertNotNull(field(FlowAdminTaskPageQuery.class, "businessId"),
                "businessId 仍为单业务筛选口径，不得删除");
    }

    /**
     * 实例级转办必须实例锁 + 独立事务：批量分组调用依赖代理拦截，二者缺一则并发或回滚失效
     */
    @Test
    void adminTransferInstanceTransactionalAndLocked() throws Exception {
        var method = FlowEngineService.class.getMethod("adminTransferInstance",
                Long.class, List.class, Long.class, String.class);
        assertNotNull(method.getAnnotation(Transaction.class), "adminTransferInstance 缺少 @Transaction");
        var lock = method.getAnnotation(Lock.class);
        assertNotNull(lock, "adminTransferInstance 缺少 @Lock");
        assertTrue(lock.value().contains("${instanceId}"),
                "adminTransferInstance 锁粒度必须为实例级：实际=" + lock.value());
        assertEquals(LockKey.FLOW_OPERATE + "${instanceId}", lock.value());
    }

    /**
     * 顶层批量转办不得包事务/锁：否则一组失败会整批回滚，跨实例互不影响的设计被破坏
     */
    @Test
    void adminTransferStaysUnlockedAndNonTransactional() throws Exception {
        var method = FlowEngineService.class.getMethod("adminTransfer", FlowAdminTransferDTO.class);
        assertNull(method.getAnnotation(Transaction.class), "adminTransfer 不应有 @Transaction（跨实例整批回滚）");
        assertNull(method.getAnnotation(Lock.class), "adminTransfer 不应有 @Lock（锁在实例级）");
    }

    // ===================== 辅助 =====================

    private static String mappingOf(java.lang.reflect.Method method) {
        var mapping = method.getAnnotation(Mapping.class);
        assertNotNull(mapping, method.getName() + " 缺少 @Mapping");
        return mapping.value();
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        return type.getDeclaredField(name);
    }
}
