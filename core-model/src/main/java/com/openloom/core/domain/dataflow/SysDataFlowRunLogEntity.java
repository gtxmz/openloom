package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfLogLevelEnum;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.dataflow.proxy.SysDataFlowRunLogEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 数据处理流运行日志：运行中按节点事件流式落库，供运行详情页增量拉取；单次运行条数有上限。
 *
 * @since 0.0.1
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_data_flow_run_log", comment = "数据处理流运行日志")
@TableIndex(name = "idx_dfrl_run", fields = {"runId", "createdAt", "id"}, comment = "按运行取日志流水（含排序稳定列）")
@EasyAlias("dataFlowRunLog")
@EntityFileProxy
@FieldNameConstants
public class SysDataFlowRunLogEntity extends CompEntity implements ProxyEntityAvailable<SysDataFlowRunLogEntity, SysDataFlowRunLogEntityProxy> {
    /**
     * 运行实例ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "运行实例ID", notNull = BoolDefault.TRUE)
    private Long runId;
    /**
     * 节点ID（定义图中的节点标识；系统级日志为空）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点ID")
    private String nodeId;
    /**
     * 节点名称快照
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "节点名称快照")
    private String nodeName;
    /**
     * 日志级别
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "日志级别（INFO/WARN/ERROR）")
    private DfLogLevelEnum level;
    /**
     * 日志正文
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "日志正文")
    private String message;
    /**
     * 日志发生时间（毫秒精度，前端按此排序与显示）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "日志发生时间")
    private LocalDateTime createdAt;
}
