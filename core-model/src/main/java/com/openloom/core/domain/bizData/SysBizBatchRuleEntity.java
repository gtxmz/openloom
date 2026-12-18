package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.bizData.proxy.SysBizBatchRuleEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务数据批量拆分规则（来源流程审批通过后，把来源数据的子表明细行逐行拆为目标模型主数据）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_batch_rule", comment = "业务数据批量拆分规则")
@TableIndex(name = "idx_batch_rule_src", fields = {"srcModelId"}, comment = "按来源模型反查拆分规则")
@EasyAlias("bizBatchRule")
@EntityFileProxy
@FieldNameConstants
public class SysBizBatchRuleEntity extends CompEntity implements ProxyEntityAvailable<SysBizBatchRuleEntity, SysBizBatchRuleEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "规则名称（人工辨识用）")
    private String name;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "来源主模型ID（承载明细行的申请单模型）")
    private Long srcModelId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, notNull = BoolDefault.TRUE, comment = "来源子表模型code（拆分数据来源的明细行）")
    private String srcSubCode;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "目标主模型ID（拆分生成的数据模型）")
    private Long targetModelId;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "字段映射JSON对象：目标主表列名→来源子表列名")
    private String fieldMapping;
}
