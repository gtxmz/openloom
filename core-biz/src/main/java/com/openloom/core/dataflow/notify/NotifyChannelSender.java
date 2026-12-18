package com.openloom.core.dataflow.notify;

import com.openloom.dataflow.engine.node.PropertyField;

import java.util.List;

/**
 * 通知渠道发送器（协议 SPI）：内置企业微信应用/机器人，业务新增实现并声明类型编码即扩展渠道协议。
 * <p>渠道实例（名称、类型编码、参数）落库在 {@code sys_data_flow_notify_channel}，发送器只负责协议细节。</p>
 *
 * @since 0.0.1
 */
public interface NotifyChannelSender {
    /**
     * 渠道类型编码（渠道实例引用；建议大写下划线，如 {@code WORK_WECHAT_APP}）
     *
     * @return 类型编码
     */
    String typeCode();

    /**
     * 类型显示名（渠道管理界面展示）
     *
     * @return 显示名
     */
    String displayName();

    /**
     * 该类型渠道实例的参数表单（渠道管理弹窗按此动态渲染）
     *
     * @return 参数字段清单
     */
    List<PropertyField> paramSchema();

    /**
     * 发送消息
     *
     * @param ctx 发送上下文
     * @throws com.openloom.common.exception.BusinessException 发送失败时
     */
    void send(NotifySendContext ctx);
}
