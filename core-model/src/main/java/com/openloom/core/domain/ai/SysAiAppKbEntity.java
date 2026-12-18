package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.ai.proxy.SysAiAppKbEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI应用与知识库的关联（多对多）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_app_kb", comment = "AI应用与知识库的关联（多对多）")
@TableIndex(name = "idx_ai_app_kb_app", fields = {"appId"}, comment = "按应用读取关联的知识库")
@EasyAlias("aiAppKb")
@EntityFileProxy
public class SysAiAppKbEntity extends CompEntity implements ProxyEntityAvailable<SysAiAppKbEntity, SysAiAppKbEntityProxy> {
    /**
     * 应用id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "应用id")
    private Long appId;
    /**
     * 知识库id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "知识库id")
    private Long kbId;
    /**
     * 序号（应用内知识库的顺序，从0开始）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "序号（应用内知识库的顺序，从0开始）")
    private Integer seq;
}
