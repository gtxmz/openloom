package com.openloom.core.domain.cluster;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.cluster.proxy.SysJobFireEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 定时任务触发协调表：一行代表「某任务在某个 fireTime 上的一次计划执行」。
 * <p>唯一键 (jobKey, fireTime, nodeScope) 保证集群内同一份计划只登记一次，
 * 各节点通过条件更新抢占执行权。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_job_fire", comment = "定时任务触发协调表")
@TableIndex(name = "uk_job_fire", fields = {"jobKey", "fireTime", "nodeScope"}, unique = true,
        comment = "同一任务同一触发时刻同一执行范围唯一")
@TableIndex(name = "idx_job_fire_status", fields = {"status", "lockExpireTime"},
        comment = "按状态与认领租约扫描补偿")
@EasyAlias("jobFire")
@EntityFileProxy
@FieldNameConstants
public class SysJobFireEntity extends Entity implements ProxyEntityAvailable<SysJobFireEntity, SysJobFireEntityProxy> {
    /**
     * 任务标识（用户任务为任务名，内置任务为 job key）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 128, notNull = BoolDefault.TRUE, comment = "任务标识")
    private String jobKey;
    /**
     * 用户任务ID（内置任务为空）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户任务ID（内置任务为空）")
    private Long taskId;
    /**
     * 计划触发时刻（秒级）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, notNull = BoolDefault.TRUE, comment = "计划触发时刻（毫秒精度：人工触发靠毫秒区分同秒多次）")
    private LocalDateTime fireTime;
    /**
     * 执行范围：CLUSTER_SINGLE=cluster；ALL_NODES=nodeId；LEADER_ONLY=leader
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "执行范围标识")
    private String nodeScope;
    /**
     * 调度语义
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "调度语义")
    private String scheduleMode;
    /**
     * 触发来源
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "触发来源")
    private String triggerType;
    /**
     * 执行状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            defaultValue = "'PENDING'", comment = "执行状态")
    private String status;
    /**
     * 认领节点ID
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "认领节点ID")
    private String nodeId;
    /**
     * 认领时的选举纪元（fencing）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "认领时的选举纪元")
    private Long fencingEpoch;
    /**
     * 认领时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "认领时间")
    private LocalDateTime claimTime;
    /**
     * 认领租约到期时间，过期仍非终态视为认领节点失联
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "认领租约到期时间")
    private LocalDateTime lockExpireTime;
    /**
     * 完成时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "完成时间")
    private LocalDateTime finishTime;
    /**
     * 已尝试次数
     */
    @TableColumn(kind = DynamicColumnKind.INT, notNull = BoolDefault.TRUE, defaultValue = "0", comment = "已尝试次数")
    private Integer attempts;
    /**
     * 最大尝试次数
     */
    @TableColumn(kind = DynamicColumnKind.INT, notNull = BoolDefault.TRUE, defaultValue = "3", comment = "最大尝试次数")
    private Integer maxAttempts;
    /**
     * 下次重试时间（status=RETRY 时生效）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "下次重试时间")
    private LocalDateTime nextRetryTime;
    /**
     * 失败原因
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "失败原因")
    private String error;
    /**
     * 结果引用（任务执行日志ID）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "结果引用（任务日志ID）")
    private Long resultRef;
}
