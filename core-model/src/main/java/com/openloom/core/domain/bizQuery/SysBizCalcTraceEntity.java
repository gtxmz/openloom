package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizCalcTraceEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 字段计算留痕：记录触发入口、输入摘要、结果、规则版本与失败原因。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_calc_trace", comment = "字段计算留痕表")
@TableIndex(name = "idx_bct_model_record_field", fields = {"modelId", "recordId", "fieldKey"}, comment = "按数据行+字段追溯计算历史")
@TableIndex(name = "idx_bct_stage_status_time", fields = {"stage", "status", "createTime"}, comment = "按阶段+状态统计失败率与差异率")
@TableIndex(name = "idx_bct_create_time", fields = {"createTime"}, comment = "按创建时间清理过期留痕")
@EasyAlias("bizCalcTrace")
@EntityFileProxy
@FieldNameConstants
public class SysBizCalcTraceEntity extends CompEntity implements ProxyEntityAvailable<SysBizCalcTraceEntity, SysBizCalcTraceEntityProxy> {
    /**
     * 数据模型ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID")
    private Long modelId;
    /**
     * 业务数据行ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "业务数据行ID")
    private Long recordId;
    /**
     * 字段标识
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "字段标识")
    private String fieldKey;
    /**
     * 触发阶段：TRIAL/SUBMIT/TASK_SAVE/APPLY/IMPORT/RECALC
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "触发阶段：TRIAL/SUBMIT/TASK_SAVE/APPLY/IMPORT/RECALC")
    private String stage;
    /**
     * 计算状态：SUCCESS/FAILED
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "计算状态：SUCCESS/FAILED")
    private String status;
    /**
     * 计算结果
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "计算结果")
    private String value;
    /**
     * 数据来源摘要JSON
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "数据来源摘要JSON")
    private String sourceRef;
    /**
     * 输入摘要
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "输入摘要")
    private String inputDigest;
    /**
     * 规则版本
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "规则版本")
    private Integer calcVer;
    /**
     * 脚本版本
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本版本")
    private Integer scriptVersion;
    /**
     * 耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "耗时（毫秒）")
    private Integer costMs;
    /**
     * 操作人ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "操作人ID")
    private Long operatorId;
    /**
     * 链路标识
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "链路标识")
    private String traceId;
}
