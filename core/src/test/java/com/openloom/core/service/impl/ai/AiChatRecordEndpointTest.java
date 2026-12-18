package com.openloom.core.service.impl.ai;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.controller.ai.AiChatController;
import com.openloom.core.controller.ai.AiChatRecordController;
import com.openloom.core.domain.ai.AiChatRecordQuery;
import com.openloom.core.domain.ai.AiChatRecordUserQuery;
import com.openloom.core.service.ai.IAiChatService;
import com.openloom.core.service.ai.IAiChatSessionService;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.data.annotation.Transaction;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.openloom.core.service.impl.ai.AiChatSessionService;

/**
 * AI聊天记录管理端接口的防漂移钉子：路由/权限码/操作日志/只读端点注解反射钉死。
 *
 * <p>背景：管理端四端点与用户侧 /aiChat 分离——用户侧类注释明示不设操作日志（防刷），管理端删除必须留痕；
 * 图片流必须走专用 /aiChatRecord/image（权限 AI_CHAT_LIST），复用 /aiChat/image 会撞动态页权限链
 * （管理员无页面权限即 403）、复用 /aiKbDoc/image 会引入隐性 kbDoc:list 依赖；
 * deleteRecordSession 缺 @Transaction 则删消息与删会话间失败将残留孤儿消息。无需数据库与容器。</p>
 */
class AiChatRecordEndpointTest {

    /**
     * 控制器类级路由与全 POST 约定：五端点映射路径钉死
     */
    @Test
    void controllerRoutesPinned() throws Exception {
        var classMapping = AiChatRecordController.class.getAnnotation(Mapping.class);
        assertNotNull(classMapping, "AiChatRecordController 缺少类级 @Mapping");
        assertEquals("/aiChatRecord", classMapping.value());
        assertNotNull(AiChatRecordController.class.getAnnotation(Post.class), "类级 @Post 缺失");

        assertEquals("/list", mappingOf(AiChatRecordController.class.getMethod("list", AiChatRecordQuery.class)));
        assertEquals("/users", mappingOf(AiChatRecordController.class.getMethod("users", AiChatRecordUserQuery.class)));
        assertEquals("/messages", mappingOf(AiChatRecordController.class.getMethod("messages", Long.class)));
        assertEquals("/delete", mappingOf(AiChatRecordController.class.getMethod("delete", Long.class)));
        assertEquals("/image", mappingOf(AiChatRecordController.class.getMethod("image", Long.class)));
    }

    /**
     * 权限码：查看类四端点共用 AI_CHAT_LIST，删除单用 AI_CHAT_DELETE（可只授权查看不授权删除）
     */
    @Test
    void endpointPermsPinned() throws Exception {
        assertEquals(Perms.AI_CHAT_LIST, authPermOf(AiChatRecordController.class.getMethod("list", AiChatRecordQuery.class)));
        assertEquals(Perms.AI_CHAT_LIST, authPermOf(AiChatRecordController.class.getMethod("users", AiChatRecordUserQuery.class)));
        assertEquals(Perms.AI_CHAT_LIST, authPermOf(AiChatRecordController.class.getMethod("messages", Long.class)));
        assertEquals(Perms.AI_CHAT_DELETE, authPermOf(AiChatRecordController.class.getMethod("delete", Long.class)));
        assertEquals(Perms.AI_CHAT_LIST, authPermOf(AiChatRecordController.class.getMethod("image", Long.class)));
    }

    /**
     * 权限码字面值钉死：菜单/角色按字面值配置，常量改名即静默失效
     */
    @Test
    void permConstantValuesPinned() {
        assertEquals("system:aiChat:list", Perms.AI_CHAT_LIST);
        assertEquals("system:aiChat:delete", Perms.AI_CHAT_DELETE);
    }

    /**
     * 删除端点操作日志：模块「AI聊天记录」、DELETE 类型
     */
    @Test
    void deleteEndpointLogged() throws Exception {
        var method = AiChatRecordController.class.getMethod("delete", Long.class);
        var log = method.getAnnotation(Log.class);
        assertNotNull(log, "delete 缺少 @Log：管理端删除将无痕");
        assertEquals("AI聊天记录", log.module());
        assertEquals(BusinessType.DELETE, log.businessType());
    }

    /**
     * 图片流端点为 @Get（覆盖类级 @Post）：前端以 img src 直连取流
     */
    @Test
    void imageEndpointIsGet() throws Exception {
        var method = AiChatRecordController.class.getMethod("image", Long.class);
        assertNotNull(method.getAnnotation(Get.class), "image 缺少 @Get：类级 @Post 将导致图片流不可直连");
        assertNull(method.getAnnotation(Post.class), "image 不应标方法级 @Post");
    }

    /**
     * 用户侧删除仍无 @Log（防刷语义保持）：管理端留痕不得漂移到用户侧接口
     */
    @Test
    void userSideDeleteSessionStaysUnglogged() throws Exception {
        var method = AiChatController.class.getMethod("deleteSession", Long.class);
        assertNull(method.getAnnotation(Log.class), "用户侧 deleteSession 不应有 @Log（防刷）");
    }

    /**
     * 接口声明齐全：控制器经接口注入调用，接口漏声明则编译期即断
     */
    @Test
    void interfaceDeclaresRecordMethods() throws Exception {
        assertNotNull(IAiChatSessionService.class.getMethod("getRecordPageList", AiChatRecordQuery.class));
        assertNotNull(IAiChatSessionService.class.getMethod("getRecordUserPageList", AiChatRecordUserQuery.class));
        assertNotNull(IAiChatSessionService.class.getMethod("getRecordMessages", Long.class));
        assertNotNull(IAiChatSessionService.class.getMethod("deleteRecordSession", Long.class));
        assertNotNull(IAiChatService.class.getMethod("writeRecordImage", Long.class));
    }

    /**
     * 管理端删除会话必须事务包裹：删消息与删会话间失败将残留孤儿消息
     */
    @Test
    void deleteRecordSessionTransactional() throws Exception {
        var method = AiChatSessionService.class.getMethod("deleteRecordSession", Long.class);
        assertNotNull(method.getAnnotation(Transaction.class), "deleteRecordSession 缺少 @Transaction");
    }

    // ===================== 辅助 =====================

    private static String mappingOf(Method method) {
        var mapping = method.getAnnotation(Mapping.class);
        assertNotNull(mapping, method.getName() + " 缺少 @Mapping");
        return mapping.value();
    }

    private static String authPermOf(Method method) {
        var authPerm = method.getAnnotation(AuthPerm.class);
        assertNotNull(authPerm, method.getName() + " 缺少 @AuthPerm");
        return authPerm.value();
    }
}
