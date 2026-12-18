package com.openloom.core.domain.log;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.log.proxy.SysTaskLogEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@Data
@Table(value = "sys_task_log", comment = "定时任务日志")
@TableIndex(name = "idx_task_log_time", fields = {"time"}, comment = "按时间查询/清理任务日志")
@TableIndex(name = "idx_task_log_task_time", fields = {"taskId", "time"}, comment = "按任务查执行记录")
@TableIndex(name = "idx_task_log_comp_time", fields = {"compId", "time"}, comment = "租户范围任务日志列表")
@TableIndex(name = "idx_task_log_fire", fields = {"jobFireId"}, comment = "按触发协调行查执行记录")
@EasyAlias("taskLog")
@EntityFileProxy
@FieldNameConstants
public class SysTaskLogEntity implements ProxyEntityAvailable<SysTaskLogEntity, SysTaskLogEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 任务id，如果是通过系统中的代码添加的定时任务，则该字段为NULL
     */
    @Column(comment = "任务id")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long taskId;
    /**
     * 运行该定时任务时的节点ID
     */
    @Column(comment = "运行该定时任务时的节点ID")
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer nodeId;
    /**
     * 任务名
     */
    @Column(comment = "任务名")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    private String name;
    /**
     * 执行结果
     */
    @Column(comment = "执行结果")
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    private Boolean success;
    /**
     * 异常堆栈
     */
    @Column(comment = "异常堆栈")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200000)
    private String stackTrace;
    /**
     * 开始执行时间
     */
    @Column(comment = "开始执行时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime time;
    /**
     * 耗时（毫秒）
     */
    @Column(comment = "耗时（毫秒）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0)
    private Long cost;
    /**
     * 触发任务的人（NULL表示系统自动触发）
     * 也可能是定时任务设定了的用户ID
     */
    @Column(comment = "触发任务的人（NULL表示系统自动触发）也可能是定时任务设定了的用户ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long userId;
    /**
     * 定时任务绑定的公司/租户的ID或者触发该任务的人所在的公司/租户的ID
     */
    @Column(comment = "定时任务绑定的公司/租户的ID或者触发该任务的人所在的公司/租户的ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long compId;
    /**
     * 用户信息
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    /**
     * 被执行的类
     */
    @Column(comment = "被执行的类")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000)
    private String method;
    /**
     * 执行任务的机器IP
     */
    @Column(comment = "执行任务的机器IP")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    private String machineIp;
    /**
     * 对应的触发协调行ID（手动重试/补跑同样有协调行）
     */
    @Column(comment = "对应的触发协调行ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    private Long jobFireId;
    /**
     * 计划触发时刻
     */
    @Column(comment = "计划触发时刻")
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3)
    private LocalDateTime fireTime;
    /**
     * 调度语义
     */
    @Column(comment = "调度语义")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private String scheduleMode;
    /**
     * 触发来源
     */
    @Column(comment = "触发来源")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private String triggerType;
    /**
     * 执行节点的稳定身份
     */
    @Column(comment = "执行节点的稳定身份")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64)
    private String nodeKey;
}
