package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryScriptEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 查询脚本：只读取数脚本，按类型区分分页/批量/选择器/聚合/钩子/字段计算。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_query_script", comment = "查询脚本表")
@TableIndex(name = "idx_bqs_business", fields = {"businessId"}, comment = "按业务检索脚本清单")
@TableIndex(name = "idx_bqs_scene", fields = {"scene"}, comment = "按脚本类型筛选")
@TableIndex(name = "idx_bqs_name", fields = {"name"}, comment = "按脚本名称检索")
@EasyAlias("bizQueryScript")
@EntityFileProxy
@FieldNameConstants
public class SysBizQueryScriptEntity extends Entity implements ProxyEntityAvailable<SysBizQueryScriptEntity, SysBizQueryScriptEntityProxy> {
    /**
     * 所属业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属业务ID")
    private Long businessId;
    /**
     * 脚本类型：QUERY_PAGE/QUERY_BY_IDS/LOOKUP/AGGREGATE/HOOK_BEFORE/HOOK_AFTER/CALC
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "脚本类型：QUERY_PAGE/QUERY_BY_IDS/LOOKUP/AGGREGATE/HOOK_BEFORE/HOOK_AFTER/CALC")
    private String scene;
    /**
     * 脚本名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "脚本名称")
    private String name;
    /**
     * 脚本说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "脚本说明")
    private String description;
    /**
     * 脚本内容
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "脚本内容")
    private String content;
    /**
     * 执行超时（秒，空=按场景默认）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "执行超时（秒，空=按场景默认）")
    private Integer timeout;
    /**
     * 脚本可跨模型访问的模型编码清单JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "脚本可跨模型访问的模型编码清单JSON")
    private String resources;
    /**
     * 声明返回列JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "声明返回列JSON")
    private String declaredColumns;
    /**
     * 声明能力JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "声明能力JSON")
    private String declaredCaps;
    /**
     * 当前生效版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前生效版本号")
    private Integer currentVersion;
    /**
     * 状态：DRAFT/PUBLISHED/DISABLED
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "状态：DRAFT/PUBLISHED/DISABLED")
    private String status;
}
