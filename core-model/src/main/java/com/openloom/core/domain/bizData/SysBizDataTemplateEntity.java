package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 业务数据动态表模板实体：物理表结构 = id/审计字段/deleted + 模型字段（由 sys_biz_data_model_field 建表生成）
 * 本实体不对应任何物理表，仅用于通用数据运行时按 asTable 换表名承载数据
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "biz_data_template", comment = "业务数据动态表模板（不对应物理表）")
@EasyAlias("bizDataTemplate")
@EntityFileProxy
public class SysBizDataTemplateEntity extends Entity implements ProxyEntityAvailable<SysBizDataTemplateEntity, SysBizDataTemplateEntityProxy> {
}
