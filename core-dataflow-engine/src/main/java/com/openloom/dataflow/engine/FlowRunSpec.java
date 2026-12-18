package com.openloom.dataflow.engine;

import com.openloom.dataflow.spi.DfOwnerTypeEnum;

/**
 * 数据处理流运行规格：引擎只接收定义与宿主归属，不再依赖独立数据流实体。
 *
 * @param ownerType    宿主类型（API=动态接口；TASK=定时任务）
 * @param ownerId      宿主记录ID
 * @param ownerVersion 宿主版本号（接口为发布版本；任务为空）
 * @param definition   图定义 JSON（宿主当前生效定义）
 * @param trigger      触发上下文
 * @since 0.0.1
 */
public record FlowRunSpec(DfOwnerTypeEnum ownerType,
                          Long ownerId,
                          Integer ownerVersion,
                          String definition,
                          TriggerContext trigger) {
}
