package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizWorkflowVersionEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_workflow_version", comment = "业务工作流版本表")
@TableIndex(name = "uk_wfver_workflow_version", fields = {"workflowId", "version"}, unique = true, comment = "现库既有唯一索引照抄：同工作流下版本号唯一")
@TableIndex(name = "idx_wfver_workflow", fields = {"workflowId"}, comment = "按工作流检索版本历史")
@EasyAlias("bizWorkflowVersion")
@EntityFileProxy
@FieldNameConstants
public class SysBizWorkflowVersionEntity extends Entity implements ProxyEntityAvailable<SysBizWorkflowVersionEntity, SysBizWorkflowVersionEntityProxy> {
    /**
     * 所属工作流ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属工作流ID")
    private Long workflowId;
    /**
     * 版本号（全新发布+1，修改发布不变）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号（全新发布+1，修改发布不变）")
    private Integer version;
    /**
     * 该版本发布的流程定义快照（WorkflowDefinition的JSON）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本发布的流程定义快照（WorkflowDefinition的JSON）")
    private String definition;
    /**
     * 版本来源：RELEASE全新发布/RELEASE_EDIT修改发布或版本编辑
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "版本来源：RELEASE全新发布/RELEASE_EDIT修改发布或版本编辑")
    private String source;
    /**
     * 版本说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "版本说明")
    private String description;
}
