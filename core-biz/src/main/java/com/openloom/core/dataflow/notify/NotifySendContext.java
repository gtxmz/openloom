package com.openloom.core.dataflow.notify;

import com.openloom.core.domain.msg.MsgType;

import java.util.List;
import java.util.Map;

/**
 * 一次渠道发送的入参：渠道实例配置、已解析的接收账号、渲染后的标题与内容。
 *
 * @param typeCode 渠道类型编码（发送器按此路由，与渠道实例的 typeCode 一致）
 * @param params   渠道实例私有参数（实例表 params 的 JSON 反序列化结果）
 * @param accounts 接收账号列表（平台账号，由接收人解析器展开）
 * @param title    渲染后的标题（可空）
 * @param content  渲染后的正文
 * @param msgType  消息类型
 * @since 0.0.1
 */
public record NotifySendContext(String typeCode, Map<String, Object> params, List<String> accounts, String title,
                                String content, MsgType msgType) {
    /**
     * 构造发送上下文
     *
     * @param typeCode 渠道类型编码
     * @param params   渠道实例参数
     * @param accounts 接收账号
     * @param title    标题，可空
     * @param content  正文
     * @param msgType  消息类型
     */
    public NotifySendContext(String typeCode, Map<String, Object> params, List<String> accounts,
                             String title, String content, MsgType msgType) {
        this.typeCode = typeCode;
        this.params = params == null ? Map.of() : params;
        this.accounts = accounts == null ? List.of() : List.copyOf(accounts);
        this.title = title == null ? "" : title;
        this.content = content == null ? "" : content;
        this.msgType = msgType == null ? MsgType.TEXT : msgType;
    }

    /**
     * 读取字符串参数
     *
     * @param key 参数键
     * @return 字符串值，缺失或非字符串时为空串
     */
    public String str(String key) {
        Object value = params.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    /**
     * 标题与正文合并后的发送正文（标题为空时原样返回正文）
     *
     * @return 发送正文
     */
    public String body() {
        return title.isBlank() ? content : title + "\n" + content;
    }

    /**
     * 实际消息类型：渠道实例配置优先，未配置时使用节点渲染模式
     *
     * @return 消息类型
     */
    public MsgType resolveMsgType() {
        String text = str("msgType");
        if (text.isEmpty()) {
            return msgType;
        }
        return "MARKDOWN".equalsIgnoreCase(text) ? MsgType.MARKDOWN : MsgType.TEXT;
    }
}
