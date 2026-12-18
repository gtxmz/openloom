package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryScriptVersionEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 查询脚本版本：全量留存，回滚只移动主表当前版本指针。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_query_script_version", comment = "查询脚本版本表")
@TableIndex(name = "idx_bqsv_script_version", fields = {"scriptId", "version"}, comment = "脚本版本链")
@EasyAlias("bizQueryScriptVersion")
@EntityFileProxy
@FieldNameConstants
public class SysBizQueryScriptVersionEntity extends Entity implements ProxyEntityAvailable<SysBizQueryScriptVersionEntity, SysBizQueryScriptVersionEntityProxy> {
    /**
     * 所属脚本ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属脚本ID")
    private Long scriptId;
    /**
     * 版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号")
    private Integer version;
    /**
     * 脚本内容快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "脚本内容快照")
    private String content;
    /**
     * 跨模型访问声明快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "跨模型访问声明快照")
    private String resources;
    /**
     * 返回列声明快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "返回列声明快照")
    private String declaredColumns;
    /**
     * 能力声明快照
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "能力声明快照")
    private String declaredCaps;
    /**
     * 编译状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "编译状态")
    private String compileStatus;
    /**
     * 编译信息
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "编译信息")
    private String compileMsg;
    /**
     * 发布时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "发布时间")
    private LocalDateTime publishTime;
    /**
     * 发布人ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "发布人ID")
    private Long publishBy;
}
