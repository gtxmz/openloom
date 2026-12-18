package com.openloom.core.domain.task;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.task.proxy.SysTaskVersionEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 定时任务脚本版本表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_task_version", comment = "定时任务脚本版本表")
@TableIndex(name = "uk_tv_task_version", fields = {"taskId", "version"}, unique = true, comment = "同任务下版本号唯一")
@TableIndex(name = "idx_tv_task", fields = {"taskId"}, comment = "按任务检索脚本版本历史")
@EasyAlias("tv")
@EntityFileProxy
@FieldNameConstants
public class SysTaskVersionEntity extends Entity implements ProxyEntityAvailable<SysTaskVersionEntity, SysTaskVersionEntityProxy> {
    /**
     * 所属任务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属任务ID")
    private Long taskId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 该版本的脚本内容
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "该版本的脚本内容")
    private String script;
}
