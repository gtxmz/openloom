package com.openloom.core.domain.file;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.file.proxy.SysFileContextEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 文件业务上下文归属：记录某个文件归属于哪条业务数据/草稿/动态页面
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_file_context", comment = "文件业务上下文归属")
@TableIndex(name = "uk_file_ctx_file_ctx", fields = {"fileId", "contextType", "contextId"}, unique = true, comment = "同一文件在同一上下文只记录一次；文件秒传复用fileId时可绑定多上下文")
@TableIndex(name = "idx_file_ctx_ctx", fields = {"contextType", "contextId"}, comment = "按上下文迁移/清理")
@EasyAlias("fileContext")
@EntityFileProxy
@FieldNameConstants
public class SysFileContextEntity extends Entity implements ProxyEntityAvailable<SysFileContextEntity, SysFileContextEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "文件ID（sys_file.id）")
    private Long fileId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "上下文类型：BIZ_DATA/BIZ_DATA_DRAFT/PAGE")
    private String contextType;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "上下文ID：数据ID/草稿ID/页面ID")
    private Long contextId;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID，仅BIZ_DATA必填")
    private Long modelId;
}
