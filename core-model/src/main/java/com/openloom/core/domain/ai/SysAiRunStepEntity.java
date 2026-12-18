package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiRunStepEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI生成步骤（只存通用摘要与载荷，不含任何场景专属字段）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_run_step", comment = "AI生成步骤（只存通用摘要与载荷，不含场景专属字段）")
@TableIndex(name = "idx_ai_run_step_run", fields = {"runId", "seq"}, comment = "按任务+序号读取步骤")
@EasyAlias("aiRunStep")
@EntityFileProxy
public class SysAiRunStepEntity extends CompEntity implements ProxyEntityAvailable<SysAiRunStepEntity, SysAiRunStepEntityProxy> {
    /**
     * 所属任务id
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属任务id")
    private Long runId;
    /**
     * 步骤序号（任务内从1开始递增）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "步骤序号（任务内从1开始递增）")
    private Integer seq;
    /**
     * 步骤类型（MODEL=模型调用，TOOL=工具调用，VALIDATE=校验，PLAN=结构计划，NOTICE=提示）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "步骤类型（MODEL/TOOL/VALIDATE/PLAN/NOTICE）")
    private AiRunStepKindEnum kind;
    /**
     * 步骤名称（如工具名 readSource、模型调用、四档校验）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "步骤名称（工具名或步骤标识）")
    private String name;
    /**
     * 步骤标题（时间线展示用，面向人的一句话）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "步骤标题（时间线展示用）")
    private String title;
    /**
     * 步骤摘要（结果概要，大载荷不入此列）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "步骤摘要（结果概要）")
    private String summary;
    /**
     * 步骤载荷（JSON，按 kind 由场景自行解释；大载荷短期保留）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "步骤载荷（JSON，按kind由场景解释）")
    private String payload;
    /**
     * 步骤状态（RUNNING=执行中，SUCCEEDED=正常结束，FAILED=失败，SKIPPED=跳过）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "步骤状态（RUNNING/SUCCEEDED/FAILED/SKIPPED）")
    private AiRunStepStatusEnum status;
    /**
     * 开始时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "开始时间")
    private LocalDateTime startedAt;
    /**
     * 结束时间（执行中为空）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "结束时间（执行中为空）")
    private LocalDateTime endedAt;
    /**
     * 耗时毫秒（结束后回填）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "耗时毫秒（结束后回填）")
    private Integer durationMs;
    /**
     * 输入token（仅模型调用步骤，精确usage）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "输入token（仅模型调用步骤）")
    private Integer inputTokens;
    /**
     * 输出token（仅模型调用步骤，精确usage）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "输出token（仅模型调用步骤）")
    private Integer outputTokens;
    /**
     * 错误详情（失败时有值）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "错误详情（失败时有值）")
    private String errorMessage;
    /**
     * 模型正文（仅模型调用步骤，超长已截断）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "模型正文（仅模型调用步骤，超长已截断）")
    private String content;
    /**
     * 模型思考过程（仅模型调用步骤，超长已截断；不进入对话消息）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "模型思考过程（仅模型调用步骤，超长已截断）")
    private String reasoning;
    /**
     * 工具入参快照（仅工具步骤，JSON，超长已截断）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "工具入参快照（JSON，超长已截断）")
    private String inputPayload;
}
