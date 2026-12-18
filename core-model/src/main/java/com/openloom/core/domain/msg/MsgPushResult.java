package com.openloom.core.domain.msg;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 消息推送结果（厂商无关）。
 *
 * @param success      是否成功
 * @param errorCode    失败码，成功时为 null
 * @param errorMessage 失败信息，成功时为 null
 * @param messageId    平台消息句柄，用于撤回等后续操作；企业微信为 msgid、钉钉为 task_id、飞书为 message_id
 * @param raw          平台原始响应的关键字段（如企微的 invaliduser、response_code）
 */
public record MsgPushResult(boolean success, Integer errorCode, String errorMessage, String messageId,
                            Map<String, Object> raw) {
    public MsgPushResult {
        raw = raw == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    /**
     * 成功结果（无消息句柄）
     *
     * @return 结果
     */
    public static MsgPushResult ok() {
        return new MsgPushResult(true, null, null, null, null);
    }

    /**
     * 成功结果
     *
     * @param messageId 平台消息句柄
     * @return 结果
     */
    public static MsgPushResult ok(String messageId) {
        return new MsgPushResult(true, null, null, messageId, null);
    }

    /**
     * 成功结果
     *
     * @param messageId 平台消息句柄
     * @param raw       平台原始响应的关键字段
     * @return 结果
     */
    public static MsgPushResult ok(String messageId, Map<String, Object> raw) {
        return new MsgPushResult(true, null, null, messageId, raw);
    }

    /**
     * 失败结果
     *
     * @param errorCode    失败码
     * @param errorMessage 失败信息
     * @param raw          平台原始响应的关键字段
     * @return 结果
     */
    public static MsgPushResult fail(Integer errorCode, String errorMessage, Map<String, Object> raw) {
        return new MsgPushResult(false, errorCode, errorMessage, null, raw);
    }
}
