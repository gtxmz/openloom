package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizWorkflowEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_workflow", comment = "业务工作流表")
@TableIndex(name = "idx_biz_workflow_business", fields = {"businessId"}, comment = "按业务检索工作流清单")
@EasyAlias("bizWorkflow")
@EntityFileProxy
@FieldNameConstants
public class SysBizWorkflowEntity extends Entity implements ProxyEntityAvailable<SysBizWorkflowEntity, SysBizWorkflowEntityProxy> {
    /**
     * 所属业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID")
    private Long businessId;
    /**
     * 流程名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "流程名称")
    private String name;
    /**
     * 流程定义（WorkflowDefinition的JSON字符串）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "流程定义（WorkflowDefinition的JSON字符串）")
    private String definition;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 流程标题规则（片段数组）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "流程标题规则（片段数组）")
    private List<FlowTitleRule> flowTitleRule;
    /**
     * 描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "描述")
    private String description;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 是否已发布过（false未发布，true已发布过）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否已发布过（false未发布，true已发布过）")
    private Boolean published;
    /**
     * 流程结束时是否给发起人发送站内消息提醒，默认关闭
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "流程结束时是否给发起人发送站内消息提醒，默认关闭")
    private Boolean finishNotifyEnabled;
}
