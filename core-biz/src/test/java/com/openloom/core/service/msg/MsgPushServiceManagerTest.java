package com.openloom.core.service.msg;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.msg.MediaHandle;
import com.openloom.core.domain.msg.MediaType;
import com.openloom.core.domain.msg.MsgPushResult;
import com.openloom.core.domain.msg.MsgTarget;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.domain.msg.PushCapability;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息推送路由测试。
 *
 * <p>钉住的是路由契约：按实现声明的厂商标识唯一注册、标识规范化、重复即阻断、
 * 未注册立即报错并可从异常看出可用厂商、默认厂商未配置时唯一实现自动选用、多实现或无实现调用期报错。</p>
 */
class MsgPushServiceManagerTest {

    @Test
    void routesByProvider() {
        var workWechat = new FakePushService("work_wechat");
        var manager = new MsgPushServiceManager();
        manager.collect(List.of(workWechat));

        assertTrue(manager.contains("work_wechat"));
        assertSame(workWechat, manager.get("work_wechat"));
        assertFalse(manager.contains("dingtalk"));
    }

    @Test
    void providerKeyIgnoresCaseAndSpaces() {
        var workWechat = new FakePushService(" Work_WeChat ");
        var manager = new MsgPushServiceManager();
        manager.collect(List.of(workWechat));

        assertTrue(manager.contains("WORK_WECHAT"));
        assertSame(workWechat, manager.get("work_wechat"));
    }

    @Test
    void duplicateProviderFailsFast() {
        var manager = new MsgPushServiceManager();
        assertThrows(BusinessException.class, () -> manager.collect(List.of(
                new FakePushService("work_wechat"),
                new FakePushService("WORK_WECHAT"))));
    }

    @Test
    void blankProviderFailsFast() {
        var manager = new MsgPushServiceManager();
        assertThrows(BusinessException.class, () -> manager.collect(List.of(new FakePushService(" "))));
    }

    @Test
    void unregisteredProviderNamesAvailableOnes() {
        var manager = new MsgPushServiceManager();
        manager.collect(List.of(new FakePushService("work_wechat")));

        var ex = assertThrows(BusinessException.class, () -> manager.get("dingtalk"));
        assertTrue(ex.getMessage().contains("未注册"));
        assertTrue(ex.getMessage().contains("work_wechat"));
    }

    @Test
    void defaultUsesSingleImplementationWhenUnconfigured() {
        var manager = new ManagerWithDefault(null);
        var workWechat = new FakePushService("work_wechat");
        manager.collect(List.of(workWechat));

        assertSame(workWechat, manager.getDefault());
    }

    @Test
    void defaultWithMultipleImplementationsAndUnconfiguredFails() {
        var manager = new ManagerWithDefault(" ");
        manager.collect(List.of(new FakePushService("work_wechat"), new FakePushService("dingtalk")));

        var ex = assertThrows(BusinessException.class, manager::getDefault);
        assertTrue(ex.getMessage().contains("未配置默认消息推送厂商"));
        assertTrue(ex.getMessage().contains("work_wechat"));
        assertTrue(ex.getMessage().contains("dingtalk"));
    }

    @Test
    void defaultWithNoImplementationFails() {
        var manager = new ManagerWithDefault(null);
        manager.collect(List.of());

        var ex = assertThrows(BusinessException.class, manager::getDefault);
        assertTrue(ex.getMessage().contains("未注册任何消息推送厂商"));
    }

    @Test
    void defaultProviderWithoutImplementationFails() {
        var manager = new ManagerWithDefault("feishu");
        manager.collect(List.of(new FakePushService("work_wechat")));

        assertThrows(BusinessException.class, manager::getDefault);
    }

    /**
     * 固定默认厂商的管理器，避免单测依赖配置服务
     */
    private static final class ManagerWithDefault extends MsgPushServiceManager {
        private final String defaultProvider;

        private ManagerWithDefault(String defaultProvider) {
            this.defaultProvider = defaultProvider;
        }

        @Override
        protected String defaultProvider() {
            return defaultProvider;
        }
    }

    /**
     * 仅用于路由测试的推送实现
     */
    private static final class FakePushService implements IMsgPushService {
        private final String provider;

        private FakePushService(String provider) {
            this.provider = provider;
        }

        @Override
        public String provider() {
            return provider;
        }

        @Override
        public Set<PushCapability> capabilities() {
            return Set.of();
        }

        @Override
        public MsgPushResult pushTextMsg(MsgTarget target, MsgType type, String content) {
            return MsgPushResult.ok();
        }

        @Override
        public MediaHandle uploadMedia(File file, MediaType type) {
            return new MediaHandle(provider, type, "media");
        }

        @Override
        public MsgPushResult pushMediaMsg(MsgTarget target, MediaHandle media) {
            return MsgPushResult.ok();
        }

        @Override
        public MsgPushResult pushCardMsg(MsgTarget target, String title, String description, String url, String btnText) {
            return MsgPushResult.ok();
        }

        @Override
        public MsgPushResult recallMsg(String messageId) {
            return MsgPushResult.ok();
        }
    }
}
