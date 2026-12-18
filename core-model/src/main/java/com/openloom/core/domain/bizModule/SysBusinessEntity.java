package com.openloom.core.domain.bizModule;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizModule.proxy.SysBusinessEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_business", comment = "业务表")
@TableIndex(name = "idx_business_module", fields = {"moduleId"}, comment = "按模块检索业务清单")
@TableIndex(name = "idx_business_name", fields = {"name"}, comment = "按业务名称检索")
@EasyAlias("business")
@EntityFileProxy
@FieldNameConstants
public class SysBusinessEntity extends Entity implements ProxyEntityAvailable<SysBusinessEntity , SysBusinessEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属模块ID")
    private Long moduleId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "业务名称")
    private String name;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序")
    private Integer sort;
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "单据号规则（片段数组）")
    private List<BillNoRule> billNoRule;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否租户/公司隔离（创建后不可修改）")
    private Boolean crossCompany;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN,
            comment = "审批通过后才写入业务主表：true=提交只置待入库、审批通过建行，默认 false=提交即入库")
    private Boolean flowCommitOnApprove;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.moduleId)
    private SysBizModuleEntity bizModel;
}
