package com.openloom.core.event;

/**
 * 实时日志发布开关事件
 *
 * @param publish 是否开启实时日志发布
 * @param nodeId  目标节点 workerId（仅该节点响应；null 表示全局，兼容无目标字段的旧消息）
 */
public record LogEvent(boolean publish, Integer nodeId) {
}
