package com.openloom.core.domain.flow;

/**
 * 流程实例反查得到的业务数据锚点（数据模型ID + 数据ID）。
 * <p>文件上下文在校验 FLOW 请求时，以实例反查的数据行为实际归属锚点，
 * 因此实例本身不作为文件归属，而是映射到 {@code BIZ_DATA/dataId}。</p>
 *
 * @param modelId 数据模型ID
 * @param dataId  业务数据ID
 */
public record FlowInstanceAnchor(Long modelId, Long dataId) {
}
