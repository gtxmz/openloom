package com.openloom.core.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.node.builtin.Templates;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.dataflow.notify.NotifyChannelSender;
import com.openloom.core.dataflow.notify.NotifyChannelTypeRegistry;
import com.openloom.core.dataflow.notify.NotifyRecipientResolver;
import com.openloom.core.dataflow.notify.NotifySendContext;
import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelDTO;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.service.dataflow.INotifyChannelService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息通知：按配置的接收人（用户/部门/角色/岗位，或/且）与渠道实例发送通知，标题与内容支持
 * {@code {{ 变量 }}} 引用上下文变量。
 * <p>通知是旁路动作：发送失败只记运行日志与错误日志，不阻断主流程；上游数据原样透传给下游。</p>
 *
 * @since 0.0.1
 */
@Component
@Slf4j
public class NotifyNode implements NodeHandler {
    /**
     * 渲染模式：文本
     */
    private static final String MODE_TEXT = "TEXT";
    /**
     * 渲染模式：Markdown
     */
    private static final String MODE_MARKDOWN = "MARKDOWN";
    /**
     * 渠道实例服务
     */
    @Inject
    private INotifyChannelService notifyChannelService;
    /**
     * 渠道类型注册表
     */
    @Inject
    private NotifyChannelTypeRegistry channelTypeRegistry;
    /**
     * 接收人解析
     */
    @Inject
    private NotifyRecipientResolver recipientResolver;

    @Override
    public String type() {
        return "builtin:notify";
    }

    @Override
    public String displayName() {
        return "消息通知";
    }

    @Override
    public String group() {
        return "flow";
    }

    @Override
    public String description() {
        return "向用户/部门/角色/岗位发送通知（或/且），渠道可选企业微信应用或群机器人；"
                + "标题与内容支持 {{变量}} 模板；发送失败不阻断流程";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public boolean startsBeforeHandle() {
        return true;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("recipients", "接收人", "assignee-list", true, List.of(), null, null,
                        "按用户/部门（含子部门）/角色/岗位选择；匹配方式可选「或」（并集）与「且」（交集）"),
                new PropertyField("channelId", "发送渠道", "channel-select", true, List.of(), null, null,
                        "选择已配置的通知渠道实例；未配置时先在渠道管理中新增"),
                new PropertyField("title", "标题", "string", false, List.of(), null, "可空，如：数据同步完成",
                        "支持 {{变量}} 引用上下文变量"),
                new PropertyField("content", "内容", "multiline", true, List.of(), null,
                        "如：本次同步 {{runId}} 完成，共写入 {{total}} 行",
                        "支持 {{变量}} 引用上下文变量", null, null),
                PropertyField.select("renderMode", "渲染模式", List.of(
                        new PropertyField.PropertyOption(MODE_TEXT, "纯文本"),
                        new PropertyField.PropertyOption(MODE_MARKDOWN, "Markdown")
                ), MODE_TEXT).withNote("渠道实例如另行配置了消息类型，以渠道配置为准")
        );
    }

    @Override
    public void validate(Map<String, Object> properties) {
        Map<String, Object> recipients = recipientMap(properties == null ? null : properties.get("recipients"));
        AssertUtils.isTrue(!recipients.isEmpty(), "消息通知需配置接收人");
        Object matchMode = recipients.get("matchMode");
        AssertUtils.isTrue(matchMode == null || isMatchMode(matchMode),
                "接收人匹配方式仅支持 OR（或）与 AND（且），实际 " + matchMode);
        AssertUtils.isTrue(hasRecipientTarget(recipients), "接收人需至少选择一类（用户/部门/角色/岗位）");
        AssertUtils.notNull(properties == null ? null : properties.get("channelId"), "消息通知需选择发送渠道");
        AssertUtils.notEmpty(properties.get("content") == null ? "" : String.valueOf(properties.get("content")).trim(),
                "消息通知需配置内容");
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        try {
            send(ctx);
        } catch (RuntimeException e) {
            ctx.log("通知发送失败：" + e.getMessage());
            log.warn("数据流通知节点发送失败：node={}", ctx.nodeName(), e);
        }
        return new DataSet[]{upstream};
    }

    /**
     * 执行发送（异常由调用方捕获，保证不阻断流程）
     *
     * @param ctx 节点上下文
     */
    private void send(NodeContext ctx) {
        Map<String, Object> properties = ctx.properties();
        SysDataflowNotifyChannelDTO channel = notifyChannelService.getEnabled(idOf(properties.get("channelId")));
        Map<String, Object> recipients = recipientMap(properties.get("recipients"));
        List<String> accounts = recipientResolver.resolve(recipients);
        if (accounts.isEmpty()) {
            ctx.log("未解析到有效接收人（用户可能已停用或过期），跳过通知");
            return;
        }
        String title = Templates.render(ctx.str("title"), ctx.evalVars());
        String content = Templates.render(ctx.str("content"), ctx.evalVars());
        MsgType msgType = MODE_MARKDOWN.equalsIgnoreCase(ctx.str("renderMode")) ? MsgType.MARKDOWN : MsgType.TEXT;
        NotifyChannelSender sender = channelTypeRegistry.get(channel.getTypeCode());
        sender.send(new NotifySendContext(channel.getTypeCode(), channel.getParams(), accounts, title, content, msgType));
        ctx.log("通知已通过[" + channel.getName() + "]发送给 " + accounts.size() + " 人");
    }

    /**
     * 解析渠道ID
     *
     * @param raw 原始配置值
     * @return 渠道ID
     */
    private Long idOf(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        String text = raw == null ? "" : String.valueOf(raw).trim();
        AssertUtils.notEmpty(text, "消息通知需选择发送渠道");
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new BusinessException("发送渠道ID不合法：" + text);
        }
    }

    /**
     * 接收人配置转映射（兼容对象与 JSON 文本）
     *
     * @param raw 原始配置
     * @return 接收人映射
     */
    private Map<String, Object> recipientMap(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        Object value = raw;
        if (raw instanceof String text) {
            if (text.isBlank()) {
                return Map.of();
            }
            try {
                value = JsonUtils.deserialize(text);
            } catch (RuntimeException e) {
                throw new BusinessException("接收人配置不是合法 JSON：" + e.getMessage());
            }
        }
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    /**
     * 匹配方式是否合法（OR/AND）
     *
     * @param raw 配置值
     * @return 合法返回 true
     */
    private boolean isMatchMode(Object raw) {
        String text = String.valueOf(raw).trim();
        return "OR".equalsIgnoreCase(text) || "AND".equalsIgnoreCase(text);
    }

    /**
     * 是否至少配置了一类接收对象
     *
     * @param recipients 接收人配置
     * @return 已配置返回 true
     */
    private boolean hasRecipientTarget(Map<String, Object> recipients) {
        for (String key : List.of("users", "depts", "roles", "posts")) {
            Object value = recipients.get(key);
            if (value instanceof java.util.Collection<?> collection && !collection.isEmpty()) {
                return true;
            }
            if (value instanceof String text && !text.isBlank()) {
                return true;
            }
        }
        return false;
    }
}
