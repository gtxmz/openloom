package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.dataflow.proxy.SysDataFlowRunNodeEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 数据处理流节点级运行记录：逐节点状态/行数/耗时/错误/样例落盘引用（运行记录页时间轴数据源）。
 *
 * @since 0.0.1
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_data_flow_run_node", comment = "数据处理流节点级运行记录")
@TableIndex(name = "idx_dfrn_run", fields = {"runId", "seq"}, comment = "按运行取节点时间轴")
@EasyAlias("dataFlowRunNode")
@EntityFileProxy
@FieldNameConstants
public class SysDataFlowRunNodeEntity extends Entity implements ProxyEntityAvailable<SysDataFlowRunNodeEntity, SysDataFlowRunNodeEntityProxy> {
    /**
     * 运行实例ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "运行实例ID", notNull = BoolDefault.TRUE)
    private Long runId;
    /**
     * 节点ID（定义图中的节点标识）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点ID")
    private String nodeId;
    /**
     * 节点类型（NodeHandler type，如 builtin:dbRead）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点类型")
    private String nodeType;
    /**
     * 节点名称快照
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点名称快照")
    private String nodeName;
    /**
     * 执行序号（拓扑序）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "执行序号（拓扑序）")
    private Integer seq;
    /**
     * 节点运行状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "节点运行状态")
    private DfNodeRunStatusEnum status;
    /**
     * 开始时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "开始时间")
    private LocalDateTime startedAt;
    /**
     * 结束时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "结束时间")
    private LocalDateTime endedAt;
    /**
     * 节点耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "节点耗时（毫秒）")
    private Integer durationMs;
    /**
     * 输入行数
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "输入行数")
    private Long rowsIn;
    /**
     * 输出行数
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "输出行数")
    private Long rowsOut;
    /**
     * 已尝试次数（含首次）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "已尝试次数（含首次）")
    private Integer attempt;
    /**
     * 错误信息
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "错误信息")
    private String errorMessage;
    /**
     * 节点样例数据转存ID（PayloadStore；dry-run/试运行时写入，正式运行为空）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "节点样例数据转存ID（PayloadStore）")
    private Long samplePayloadId;
}
