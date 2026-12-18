package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiSceneEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI生成场景（平台级生成能力的可配置单元，如在线组件、动态页面视图）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_scene", comment = "AI生成场景（平台级生成能力的可配置单元）")
@TableIndex(name = "idx_ai_scene_key", fields = {"sceneKey"}, comment = "按场景键读取场景配置")
@EasyAlias("aiScene")
@EntityFileProxy
public class SysAiSceneEntity extends CompEntity implements ProxyEntityAvailable<SysAiSceneEntity, SysAiSceneEntityProxy> {
    /**
     * 场景键（租户内唯一，如 onlineComp、view）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "场景键（租户内唯一，如 onlineComp、view）")
    private String sceneKey;
    /**
     * 场景名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "场景名称")
    private String name;
    /**
     * 场景说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "场景说明")
    private String description;
    /**
     * 默认对话模型id（DIALOG类型模型）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "默认对话模型id（DIALOG类型模型）")
    private Long modelId;
    /**
     * 系统提示词（场景级生成约束）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "系统提示词（场景级生成约束）")
    private String systemPrompt;
    /**
     * 单次任务步数上限（可空则用全局默认）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "单次任务步数上限（可空则用全局默认）")
    private Integer maxSteps;
    /**
     * 单次任务token上限（可空则用全局默认）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "单次任务token上限（可空则用全局默认）")
    private Integer maxTokensPerRun;
    /**
     * 工具白名单（逗号分隔的工具id，空表示该场景全部已注册工具可用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "工具白名单（逗号分隔工具id，空表示全部可用）")
    private String toolWhitelist;
    /**
     * 策略覆盖（JSON，超时/压缩阈值等，可空则用全局默认）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "策略覆盖（JSON，超时/压缩阈值等，可空则用全局默认）")
    private String policyJson;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enabled;
    /**
     * 当前版本号（每次配置变更递增）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "当前版本号（每次配置变更递增）")
    private Integer version;
    /**
     * 当前配置状态（DRAFT=有未发布改动，PUBLISHED=与已发布版本一致）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "当前配置状态（DRAFT/PUBLISHED）")
    private AiSceneStatusEnum status;
}
