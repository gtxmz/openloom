package com.openloom.core.domain.task;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.strategy.AESEncryptionStrategy;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.task.proxy.SysTaskEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 定时任务表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_task", comment = "定时任务表")
@TableIndex(name = "idx_task_name", fields = {"name"}, comment = "按任务名检索定时任务")
@TableIndex(name = "sys_task_user_id", fields = {"userId"}, comment = "按用户检索定时任务")
@EasyAlias("task")
@EntityFileProxy
@FieldNameConstants
public class SysTaskEntity extends Entity implements ProxyEntityAvailable<SysTaskEntity, SysTaskEntityProxy> {
    /**
     * 任务名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "任务名")
    private String name;
    /**
     * 任务介绍
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "任务介绍")
    private String description;
    /**
     * 脚本内容（脚本任务必填；数据流任务以空串占位）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, notNull = BoolDefault.TRUE, comment = "脚本内容")
    private String script;
    /**
     * cron表达式（非必填，空串表示未填写）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, notNull = BoolDefault.TRUE, defaultValue = "''", comment = "cron表达式")
    private String cronExpression;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本执行超时（秒），空=按场景默认")
    private Integer timeout;
    /**
     * 是否立即执行一次，后面按cron表达式触发执行
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否立即执行一次，后面按cron表达式触发执行")
    private Boolean runOnce;
    /**
     * 是否允许并发执行
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否允许并发执行")
    private Boolean concurrent;
    /**
     * 调度语义（对应列 schedule_mode）：CLUSTER_SINGLE=全集群一次；ALL_NODES=每节点一次；LEADER_ONLY=仅 leader 执行
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            defaultValue = "'CLUSTER_SINGLE'", comment = "调度语义（CLUSTER_SINGLE/ALL_NODES/LEADER_ONLY）对应列 schedule_mode")
    private String scheduleMode;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 上次运行时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "上次运行时间")
    private LocalDateTime lastRunTime;
    /**
     * 下次运行时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "下次运行时间")
    private LocalDateTime nextRunTime;
    /**
     * 运行该定时任务时需要基于的公司/租户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "运行该定时任务时需要基于的公司/租户ID")
    private Long compId;
    /**
     * 运行该定时任务时需要基于的用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "运行该定时任务时需要基于的用户ID")
    private Long userId;
    /**
     * 当前脚本版本号（0=无历史版本）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前脚本版本号（0=无历史版本）")
    private Integer version;
    /**
     * 任务类型：SCRIPT=脚本任务；DATA_FLOW=数据处理流任务
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "任务类型（SCRIPT=脚本；DATA_FLOW=数据处理流）")
    private String taskType;
    /**
     * 数据处理流定义（JSON，taskType=DATA_FLOW 时生效）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "数据处理流定义（JSON，DATA_FLOW 类型使用）")
    private String flowDefinition;
    /**
     * 调度时区：参与 cron 触发时刻与下次运行时间计算，空回退 Asia/Shanghai（与历史调度行为一致）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "调度时区（如 Asia/Shanghai），空回退 Asia/Shanghai")
    private String zone;
    /**
     * 用户信息
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.compId)
    private SysCompEntity company;

    public SysTaskDTO toDTO() {
        return BeanUtils.copyProperties(this, SysTaskDTO.class);
    }
}
