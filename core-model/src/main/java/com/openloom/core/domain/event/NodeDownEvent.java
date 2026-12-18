package com.openloom.core.domain.event;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 节点失联事件：主节点存活扫描发现节点心跳超过过期阈值并置为 OFFLINE 后经事件总线广播。
 * <p>sys_node 状态是唯一真相，事件仅用于实时唤醒；消费者应幂等处理，事件丢失由数据库状态与周期扫描兜底。</p>
 *
 * @param eventId       事件ID（排障用）
 * @param nodeId        失联节点ID
 * @param advertiseUrl  失联节点对外服务地址
 * @param epoch         发布时的选举纪元
 * @param heartbeatTime 失联节点最后一次心跳时间
 * @param downTime      判定离线时间
 */
public record NodeDownEvent(@NonNull String eventId, @NonNull String nodeId, @Nullable String advertiseUrl,
                            @Nullable Long epoch, @Nullable LocalDateTime heartbeatTime,
                            @NonNull LocalDateTime downTime) {
}
