package com.openloom.core.domain.bizData;

import java.util.Map;

/**
 * 流程实例表单数据读取结果（编辑渠道感知）
 * <p>编辑流程实例在途（存在 status=PENDING 的暂存行）时返回暂存展示形态与暂存版本；
 * 发起草稿（status=DRAFT/PENDING 的草稿行）同样取草稿副本，但不属于编辑在途；
 * 其余情况返回业务行与业务行版本（与 IBizDataService#readDataRow 同形态）。</p>
 *
 * @param data        表单数据（key=列名，含子表模型code键；数据不存在时为null）
 * @param version     提交基线版本（编辑渠道=暂存version；否则=业务行version；无版本列模型为null）
 * @param pendingEdit 是否编辑在途（true=对已有数据的修改审批中尚未生效；发起草稿/新增未入库为 false）
 */
public record BizInstanceFormData(Map<String, Object> data, Long version, boolean pendingEdit) {
}
