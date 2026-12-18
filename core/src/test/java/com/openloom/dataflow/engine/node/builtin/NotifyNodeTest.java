package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.dataflow.engine.node.builtin.NotifyNode;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataFlowContext;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.MaterializeBudget;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.TriggerContext;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.dataflow.notify.NotifyChannelSender;
import com.openloom.core.dataflow.notify.NotifyChannelTypeRegistry;
import com.openloom.core.dataflow.notify.NotifyRecipientResolver;
import com.openloom.core.dataflow.notify.NotifySendContext;
import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelDTO;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.service.dataflow.INotifyChannelService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息通知节点测试：配置校验（接收人/匹配方式/渠道/内容）、模板渲染、通知失败不阻断、无有效接收人跳过。
 *
 * @since 0.0.1
 */
class NotifyNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private final NotifyNode node = new NotifyNode();

    private final StubResolver resolver = new StubResolver();

    private final StubChannelService channelService = new StubChannelService();

    private final RecordingSender sender = new RecordingSender();

    private void wire() {
        var registry = new NotifyChannelTypeRegistry();
        registry.collect(List.of(sender));
        inject(node, "notifyChannelService", channelService);
        inject(node, "channelTypeRegistry", registry);
        inject(node, "recipientResolver", resolver);
    }

    @Test
    void validateAcceptsCompleteConfiguration() {
        assertDoesNotThrow(() -> node.validate(Map.of(
                "recipients", Map.of("matchMode", "OR", "users", List.of(1)),
                "channelId", 1L,
                "content", "内容")));
    }

    @Test
    void validateRejectsMissingRecipients() {
        var error = assertThrows(BusinessException.class,
                () -> node.validate(Map.of("channelId", 1L, "content", "内容")));
        assertTrue(error.getMsg().contains("接收人"));
    }

    @Test
    void validateRejectsIllegalMatchModeAndEmptyTarget() {
        var badMode = assertThrows(BusinessException.class, () -> node.validate(Map.of(
                "recipients", Map.of("matchMode", "XOR", "users", List.of(1)),
                "channelId", 1L, "content", "内容")));
        assertTrue(badMode.getMsg().contains("OR"));
        var noTarget = assertThrows(BusinessException.class, () -> node.validate(Map.of(
                "recipients", Map.of("matchMode", "OR"), "channelId", 1L, "content", "内容")));
        assertTrue(noTarget.getMsg().contains("至少选择一类"));
    }

    @Test
    void validateRejectsMissingChannelOrContent() {
        var noChannel = assertThrows(BusinessException.class, () -> node.validate(Map.of(
                "recipients", Map.of("users", List.of(1)), "content", "内容")));
        assertTrue(noChannel.getMsg().contains("渠道"));
        var noContent = assertThrows(BusinessException.class, () -> node.validate(Map.of(
                "recipients", Map.of("users", List.of(1)), "channelId", 1L)));
        assertTrue(noContent.getMsg().contains("内容"));
    }

    @Test
    void sendsRenderedTemplateAndPassesThroughUpstream() {
        wire();
        resolver.accounts = List.of("zhangsan");
        var upstream = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})));
        var ctx = context(Map.of(
                "recipients", Map.of("users", List.of(1)),
                "channelId", 1L,
                "title", "同步完成",
                "content", "本次写入 {{total}} 行",
                "renderMode", "MARKDOWN"), Map.of("total", 5));

        var outputs = node.handle(ctx, List.of(upstream));

        assertSame(upstream, outputs[0]);
        assertNotNull(sender.last, "应调用渠道发送器");
        assertEquals("同步完成\n本次写入 5 行", sender.last.body());
        assertEquals(MsgType.MARKDOWN, sender.last.resolveMsgType());
        assertEquals(List.of("zhangsan"), sender.last.accounts());
    }

    @Test
    void sendFailureDoesNotBlockFlow() {
        wire();
        resolver.failure = new BusinessException("推送服务不可用");
        var upstream = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})));
        var ctx = context(Map.of(
                "recipients", Map.of("users", List.of(1)),
                "channelId", 1L,
                "content", "内容"), Map.of());

        var outputs = node.handle(ctx, List.of(upstream));

        assertSame(upstream, outputs[0]);
        assertTrue(ctx.flow().logs().stream().anyMatch(line -> line.contains("通知发送失败")));
    }

    @Test
    void skipsWhenNoEffectiveRecipient() {
        wire();
        resolver.accounts = List.of();
        var ctx = context(Map.of(
                "recipients", Map.of("users", List.of(1)),
                "channelId", 1L,
                "content", "内容"), Map.of());

        node.handle(ctx, List.of(DataSet.empty(COLUMNS)));

        assertNull(sender.last);
        assertTrue(ctx.flow().logs().stream().anyMatch(line -> line.contains("跳过通知")));
    }

    private static NodeContext context(Map<String, Object> properties, Map<String, Object> vars) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", vars),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return flow.nodeContext("notify", "消息通知", "builtin:notify", properties);
    }

    private static void inject(Object target, String fieldName, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 接收人解析桩：返回预设账号或抛出预设异常
     */
    private static final class StubResolver extends NotifyRecipientResolver {

        private List<String> accounts = List.of();

        private RuntimeException failure;

        @Override
        public List<String> resolve(Map<String, Object> recipients) {
            if (failure != null) {
                throw failure;
            }
            return accounts;
        }
    }

    /**
     * 渠道实例服务桩：固定返回一个启用渠道
     */
    private static final class StubChannelService implements INotifyChannelService {

        @Override
        public List<SysDataflowNotifyChannelDTO> list() {
            return List.of();
        }

        @Override
        public Long save(SysDataflowNotifyChannelDTO dto) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SysDataflowNotifyChannelDTO getEnabled(Long id) {
            var dto = new SysDataflowNotifyChannelDTO();
            dto.setId(id);
            dto.setName("测试渠道");
            dto.setTypeCode(RecordingSender.TYPE_CODE);
            dto.setEnabled(true);
            dto.setParams(Map.of());
            return dto;
        }
    }

    /**
     * 记录最后一次发送入参的发送器
     */
    private static final class RecordingSender implements NotifyChannelSender {

        private static final String TYPE_CODE = "TEST";

        private NotifySendContext last;

        @Override
        public String typeCode() {
            return TYPE_CODE;
        }

        @Override
        public String displayName() {
            return "测试渠道类型";
        }

        @Override
        public List<PropertyField> paramSchema() {
            return List.of();
        }

        @Override
        public void send(NotifySendContext ctx) {
            this.last = ctx;
        }
    }
}
