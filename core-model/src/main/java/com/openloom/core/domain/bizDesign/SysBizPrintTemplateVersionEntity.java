package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizPrintTemplateVersionEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 业务打印模板版本实体
 * <p>存储打印模板的历史版本快照，与视图版本表同机制。</p>
 *
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_print_template_version", comment = "业务打印模板版本表")
@TableIndex(name = "uk_bptv_template_version", fields = {"templateId", "version"}, unique = true, comment = "同模板下版本号唯一")
@TableIndex(name = "idx_bptv_template", fields = {"templateId"}, comment = "按模板检索版本历史")
@EasyAlias("bizPrintTemplateVersion")
@EntityFileProxy
@FieldNameConstants
public class SysBizPrintTemplateVersionEntity extends Entity implements ProxyEntityAvailable<SysBizPrintTemplateVersionEntity, SysBizPrintTemplateVersionEntityProxy> {
    /**
     * 所属打印模板ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属打印模板ID")
    private Long templateId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本模板内容快照（Univer Workbook JSON）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本模板内容快照")
    private String template;
    /**
     * 版本说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "版本说明")
    private String description;
}
