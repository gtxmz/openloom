package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryRunLogEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 查询运行日志：仅记录失败、超时、慢查询与内存分页触顶，供监控与排障。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_query_run_log", comment = "业务查询运行日志表")
@TableIndex(name = "idx_bqrl_model_scene_time", fields = {"modelId", "scene", "createTime"}, comment = "按模型+场景统计")
@TableIndex(name = "idx_bqrl_create_time", fields = {"createTime"}, comment = "按时间窗清理与聚合")
@EasyAlias("bizQueryRunLog")
@EntityFileProxy
@FieldNameConstants
public class SysBizQueryRunLogEntity extends CompEntity implements ProxyEntityAvailable<SysBizQueryRunLogEntity, SysBizQueryRunLogEntityProxy> {
    /**
     * 数据模型ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID")
    private Long modelId;
    /**
     * 读场景
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "读场景")
    private String scene;
    /**
     * 查询方案ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "查询方案ID")
    private Long planId;
    /**
     * 脚本ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "脚本ID")
    private Long scriptId;
    /**
     * 脚本版本号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本版本号")
    private Integer scriptVersion;
    /**
     * 耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "耗时（毫秒）")
    private Integer costMs;
    /**
     * 返回行数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "返回行数")
    private Integer rowCount;
    /**
     * 总数语义：EXACT/ESTIMATED/UNKNOWN
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "总数语义：EXACT/ESTIMATED/UNKNOWN")
    private String totalMode;
    /**
     * 是否成功
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否成功")
    private Boolean success;
    /**
     * 错误摘要
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "错误摘要")
    private String error;
}
