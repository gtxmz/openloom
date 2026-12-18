package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiRunEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI生成任务（一次用户提问驱动的完整生成执行，可归因到场景与业务对象）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_run", comment = "AI生成任务（一次用户提问驱动的完整生成执行，可归因到场景与业务对象）")
@TableIndex(name = "idx_ai_run_scene_biz", fields = {"sceneKey", "bizType", "bizId"}, comment = "按场景+业务对象读取生成记录")
@TableIndex(name = "idx_ai_run_status", fields = {"status"}, comment = "按状态筛执行中任务")
@TableIndex(name = "idx_ai_run_status_active", fields = {"status", "lastActiveAt"}, comment = "按状态+最后活动时间收口僵尸任务")
@TableIndex(name = "idx_ai_run_parent", fields = {"parentRunId"}, comment = "按父任务读取续跑链")
@EasyAlias("aiRun")
@EntityFileProxy
public class SysAiRunEntity extends CompEntity implements ProxyEntityAvailable<SysAiRunEntity, SysAiRunEntityProxy> {
    /**
     * 场景键（对应 sys_ai_scene.scene_key，如 onlineComp）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "场景键（对应 sys_ai_scene.scene_key）")
    private String sceneKey;
    /**
     * 业务类型（如 onlineComp，与 bizId 配合定位业务对象）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "业务类型（与 bizId 配合定位业务对象）")
    private String bizType;
    /**
     * 业务对象id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "业务对象id")
    private Long bizId;
    /**
     * 用户需求原文（永不压缩，用于回看与归因）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "用户需求原文（永不压缩）")
    private String prompt;
    /**
     * 使用的对话模型id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "使用的对话模型id")
    private Long modelId;
    /**
     * 模型标识快照（模型改名或删除后仍可追溯）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "模型标识快照（便于追溯）")
    private String modelName;
    /**
     * 执行状态（RUNNING=执行中，SUCCEEDED=正常结束，FAILED=失败，INTERRUPTED=被中断，TIMEOUT=超时）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "执行状态（RUNNING/SUCCEEDED/FAILED/INTERRUPTED/TIMEOUT）")
    private AiRunStatusEnum status;
    /**
     * 步骤数
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "步骤数")
    private Integer stepCount;
    /**
     * 输入token累计（仅模型返回的精确usage）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "输入token累计（仅精确usage）")
    private Integer inputTokens;
    /**
     * 输出token累计（仅模型返回的精确usage）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "输出token累计（仅精确usage）")
    private Integer outputTokens;
    /**
     * 开始时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "开始时间")
    private LocalDateTime startedAt;
    /**
     * 结束时间（运行中为空）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "结束时间（运行中为空）")
    private LocalDateTime endedAt;
    /**
     * 失败归因分类（仅失败时有值）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "失败归因分类（MODEL/TOOL/VALIDATE/PLATFORM/BUDGET）")
    private AiRunFailCategoryEnum failCategory;
    /**
     * 失败详情
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "失败详情")
    private String errorMessage;
    /**
     * 场景版本号快照（发起时场景的已发布版本）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "场景版本号快照（发起时场景的已发布版本）")
    private Integer sceneVersion;
    /**
     * 父任务id（续跑时指向上一轮任务，首轮为空）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "父任务id（续跑时指向上一轮任务，首轮为空）")
    private Long parentRunId;
    /**
     * 最后活动时间（创建时等于开始时间，每次步骤写入刷新；用于收口长时间无活动的僵尸任务）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最后活动时间（用于收口僵尸任务）")
    private LocalDateTime lastActiveAt;
}
