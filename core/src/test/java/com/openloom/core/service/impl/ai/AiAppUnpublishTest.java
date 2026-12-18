package com.openloom.core.service.impl.ai;

import com.openloom.common.annotation.Lock;
import com.openloom.common.annotation.Log;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.controller.ai.AiAppController;
import com.openloom.core.service.ai.IAiAppService;
import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.ai.AiAppService;
import com.openloom.core.service.impl.ai.AiChatService;

/**
 * AI应用取消发布的防漂移钉子：发布/取消发布成对同构，注解与权限码反射钉死。
 *
 * <p>背景：应用发布态被两处消费——设计器下拉（publishedList 仅查 PUBLISHED）与运行时对话
 * （AiChatService.assertCanChat 校验 PUBLISHED）。取消发布是发布后唯一退出口：
 * @CacheRemove 若漏 AI_APP_TAG，取消后详情/下拉缓存最长陈旧 1 小时，设计器仍能选到已取消的应用；
 * @Lock/@Transaction 缺失则并发编辑与状态切换交错。控制器写接口统一收口为超管专属
 * （@SuperAdmin），不再对外开放权限码入口。无需数据库与容器。</p>
 */
class AiAppUnpublishTest {

    /**
     * 取消发布的缓存/锁/事务注解须与发布完全同构：tags 兜底断言 AI_APP_TAG 的具体值，
     * 同构断言防的是后续只改 publish 忘了 unpublish 的漂移。
     */
    @Test
    void unpublishAnnotationsMatchPublish() throws Exception {
        var publish = AiAppService.class.getMethod("publish", Long.class);
        var unpublish = AiAppService.class.getMethod("unpublish", Long.class);

        var unpublishCacheRemove = cacheRemoveOf(unpublish);
        assertTrue(tagsOf(unpublishCacheRemove.tags()).contains(CacheKey.AI_APP_TAG),
                "unpublish 的 @CacheRemove 缺 AI_APP_TAG：取消后详情/下拉缓存将陈旧");
        assertEquals(tagsOf(cacheRemoveOf(publish).tags()), tagsOf(unpublishCacheRemove.tags()),
                "unpublish 与 publish 的 @CacheRemove tags 不一致");

        assertEquals(LockKey.AI_APP_EDIT, lockOf(unpublish).value());
        assertEquals(lockOf(publish).value(), lockOf(unpublish).value(),
                "unpublish 与 publish 的 @Lock 锁键不一致");

        assertNotNull(unpublish.getAnnotation(Transaction.class), "unpublish 缺少 @Transaction");
    }

    /**
     * 接口声明 unpublish：控制器经接口注入调用，接口漏声明则编译期即断。
     */
    @Test
    void interfaceDeclaresUnpublish() throws Exception {
        assertNotNull(IAiAppService.class.getMethod("unpublish", Long.class));
    }

    /**
     * 控制器 /unpublish 的映射、超管鉴权与操作日志：写接口统一仅超管可用，
     * 操作日志与 publish 同为 UPDATE 类型、模块「AI应用」。
     */
    @Test
    void unpublishEndpointRequiresSuperAdmin() throws Exception {
        var method = AiAppController.class.getMethod("unpublish", Long.class);

        var mapping = method.getAnnotation(Mapping.class);
        assertNotNull(mapping, "unpublish 缺少 @Mapping");
        assertEquals("/unpublish", mapping.value());

        var superAdmin = method.getAnnotation(SuperAdmin.class);
        assertNotNull(superAdmin, "unpublish 缺少 @SuperAdmin");

        var log = method.getAnnotation(Log.class);
        assertNotNull(log, "unpublish 缺少 @Log");
        assertEquals("AI应用", log.module());
        assertEquals(BusinessType.UPDATE, log.businessType());
    }

    // ===================== 辅助 =====================

    private static CacheRemove cacheRemoveOf(Method method) {
        var anno = method.getAnnotation(CacheRemove.class);
        assertNotNull(anno, method.getName() + " 缺少 @CacheRemove：状态切换将不清应用缓存");
        return anno;
    }

    private static Lock lockOf(Method method) {
        var anno = method.getAnnotation(Lock.class);
        assertNotNull(anno, method.getName() + " 缺少 @Lock：并发编辑与状态切换将交错");
        return anno;
    }

    private static Set<String> tagsOf(String tags) {
        return Arrays.stream(tags.split(",")).map(String::trim).collect(Collectors.toSet());
    }
}
