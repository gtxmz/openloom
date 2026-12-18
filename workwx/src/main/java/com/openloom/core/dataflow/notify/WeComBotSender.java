package com.openloom.core.dataflow.notify;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.domain.msg.MsgType;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.core.service.impl.http.HttpSupport;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 企业微信群机器人渠道：直接 POST 群机器人 webhook（不依赖企业应用与通讯录映射）。
 * <p>消息体支持 text 与 markdown；text 可用 @手机号 提醒群成员。</p>
 *
 * @since 0.0.1
 */
@Component
public class WeComBotSender implements NotifyChannelSender {
    /**
     * 类型编码
     */
    public static final String TYPE_CODE = "WORK_WECHAT_BOT";

    @Override
    public String typeCode() {
        return TYPE_CODE;
    }

    @Override
    public String displayName() {
        return "企业微信机器人";
    }

    @Override
    public List<PropertyField> paramSchema() {
        return List.of(
                new PropertyField("webhook", "Webhook 地址", "string", true, List.of(), null,
                        "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...",
                        "群机器人 Webhook 完整地址（企微群设置 → 群机器人 → 添加后复制）"),
                PropertyField.select("msgType", "消息类型", List.of(
                        new PropertyField.PropertyOption("TEXT", "文本"),
                        new PropertyField.PropertyOption("MARKDOWN", "Markdown")
                ), "TEXT"),
                new PropertyField("atMobiles", "@手机号", "string", false, List.of(), null, "多个手机号用逗号分隔",
                        "仅文本消息支持 @ 提醒；不填则仅发送正文")
        );
    }

    @Override
    public void send(NotifySendContext ctx) {
        String webhook = ctx.str("webhook");
        AssertUtils.notEmpty(webhook, "企业微信机器人渠道未配置 Webhook 地址");
        MsgType msgType = ctx.resolveMsgType();
        Map<String, Object> body = new LinkedHashMap<>();
        if (msgType == MsgType.MARKDOWN) {
            body.put("msgtype", "markdown");
            body.put("markdown", Map.of("content", ctx.body()));
        } else {
            body.put("msgtype", "text");
            Map<String, Object> text = new LinkedHashMap<>();
            text.put("content", ctx.body());
            body.put("text", text);
            List<String> atMobiles = atMobilesOf(ctx.str("atMobiles"));
            if (!atMobiles.isEmpty()) {
                body.put("mentioned_mobile_list", atMobiles);
            }
        }
        HttpResult result = HttpSupport.post(webhook).jsonBody(body).executeResult();
        AssertUtils.isTrue(result.successful(), "企业微信机器人推送失败：HTTP " + result.statusCode());
        String errmsg = errorMessageOf(result.bodyText());
        AssertUtils.notNull(errmsg, "企业微信机器人推送失败：" + errmsg);
    }

    /**
     * 解析返回体，成功（errcode 为空或 0）返回 null，否则返回错误信息
     *
     * @param bodyText 响应体文本
     * @return 错误信息，成功时为 null
     */
    private String errorMessageOf(String bodyText) {
        if (bodyText == null || bodyText.isBlank()) {
            return null;
        }
        try {
            Object parsed = JsonUtils.deserialize(bodyText);
            if (parsed instanceof Map<?, ?> map) {
                Object errcode = map.get("errcode");
                if (errcode == null || "0".equals(String.valueOf(errcode))) {
                    return null;
                }
                Object errmsg = map.get("errmsg");
                return "errcode=" + errcode + (errmsg == null ? "" : "，" + errmsg);
            }
        } catch (RuntimeException ignored) {
            // 非 JSON 响应按 HTTP 状态判定
        }
        return null;
    }

    /**
     * 解析 @手机号列表（逗号/中文逗号/空格分隔）
     *
     * @param text 配置文本
     * @return 手机号清单
     */
    private List<String> atMobilesOf(String text) {
        List<String> list = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return list;
        }
        for (String part : text.split("[,，\\s]+")) {
            if (!part.isBlank()) {
                list.add(part.trim());
            }
        }
        return list;
    }
}
