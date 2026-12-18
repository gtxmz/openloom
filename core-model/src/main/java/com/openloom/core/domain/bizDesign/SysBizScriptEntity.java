package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.proxy.SysBizScriptEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_script", comment = "业务脚本表")
@TableIndex(name = "idx_biz_script_business", fields = {"businessId"}, comment = "按业务检索脚本清单")
@EasyAlias("bizScript")
@EntityFileProxy
@FieldNameConstants
public class SysBizScriptEntity extends Entity implements ProxyEntityAvailable<SysBizScriptEntity, SysBizScriptEntityProxy> {
    /**
     * 所属业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID")
    private Long businessId;
    /**
     * 脚本名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "脚本名称")
    private String name;
    /**
     * 触发事件：beforeSubmit提交前 taskNode任务节点 afterSave保存后
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "触发事件：beforeSubmit提交前 taskNode任务节点 afterSave保存后")
    private String event;
    /**
     * 脚本内容（JAVA代码）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "脚本内容（JAVA代码）")
    private String content;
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
     * 是否忽略异常（脚本抛异常时不影响主流程）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否忽略异常（脚本抛异常时不影响主流程）")
    private Boolean ignoreException;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本执行超时（秒），空=按场景默认")
    private Integer timeout;
}
