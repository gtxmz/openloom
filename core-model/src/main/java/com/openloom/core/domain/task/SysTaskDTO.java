package com.openloom.core.domain.task;

import com.easy.query.core.annotation.Encryption;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Pattern;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class SysTaskDTO {
    /**
     * 任务ID
     */
    private Long id;
    /**
     * 任务名
     */
    @NotBlank(message = "任务名不能为空")
    @Length(max = 30, message = "任务名长度不能超过30个字符")
    private String name;
    /**
     * 任务介绍
     */
    @Length(max = 255, message = "任务介绍长度不能超过255个字符")
    private String description;
    /**
     * 脚本内容（脚本任务必填；数据流任务无需填写）
     */
    private String script;
    /**
     * cron表达式（非必填，为空时任务强制停用，仅支持手动立即执行）
     */
    @Length(max = 50, message = "cron表达式长度不能超过50个字符")
    private String cronExpression;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @Max(value = 86400, message = "脚本执行超时不能大于86400秒（24小时）")
    @Min(value = 1, message = "脚本执行超时不能小于1秒")
    private Integer timeout;
    /**
     * 是否立即执行一次，后面按cron表达式触发执行
     */
    @NotNull(message = "是否立即执行一次不能为空")
    private Boolean runOnce;
    /**
     * 是否允许并发执行
     */
    @NotNull(message = "是否允许并发执行不能为空")
    private Boolean concurrent;
    /**
     * 调度语义：CLUSTER_SINGLE=全集群一次；ALL_NODES=每节点一次；LEADER_ONLY=仅 leader 执行
     */
    @Pattern(value = "CLUSTER_SINGLE|ALL_NODES|LEADER_ONLY", message = "调度语义只能是 CLUSTER_SINGLE、ALL_NODES 或 LEADER_ONLY")
    private String scheduleMode;
    /**
     * 是否启用
     */
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    /**
     * 上次运行时间
     */
    private LocalDateTime lastRunTime;
    /**
     * 下次运行时间
     */
    private LocalDateTime nextRunTime;
    /**
     * 运行该定时任务时需要基于的公司/租户ID
     */
    private Long compId;
    /**
     * 运行该定时任务时需要基于的用户ID
     */
    private Long userId;
    /**
     * 当前脚本版本号（0=无历史版本）
     */
    private Integer version;
    /**
     * 任务类型：SCRIPT=脚本任务（缺省）；DATA_FLOW=数据处理流任务
     */
    private String taskType;
    /**
     * 数据处理流定义（JSON，taskType=DATA_FLOW 时必填）
     */
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，DTO 投影读取必须解密
    private String flowDefinition;
    /**
     * 调度时区（如 Asia/Shanghai），空回退 Asia/Shanghai（与历史调度行为一致）
     */
    @Length(max = 64, message = "调度时区长度不能超过64个字符")
    private String zone;
    private String user;
    private String company;

    public SysTaskEntity toEntity() {
        return BeanUtils.copyProperties(this, SysTaskEntity.class);
    }
}
