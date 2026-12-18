package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.bizData.proxy.SysBizDataDraftEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 业务数据草稿：创建模式（含发起流程）下尚未落库时，为文件上传提供临时上下文
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_data_draft", comment = "业务数据草稿")
@TableIndex(name = "idx_biz_data_draft_expire", fields = {"expireTime"}, comment = "过期清理")
@EasyAlias("bizDataDraft")
@EntityFileProxy
@FieldNameConstants
public class SysBizDataDraftEntity extends CompEntity implements ProxyEntityAvailable<SysBizDataDraftEntity, SysBizDataDraftEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "业务ID")
    private Long businessId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "数据模型ID")
    private Long modelId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "创建人ID")
    private Long userId;

    @TableColumn(kind = DynamicColumnKind.DATETIME, notNull = BoolDefault.TRUE, comment = "过期时间")
    private LocalDateTime expireTime;
}
