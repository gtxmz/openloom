package com.openloom.core.domain.ai;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.converter.EasyQueryEnumStringConverter;
import com.openloom.core.domain.ai.proxy.SysAiSceneVersionEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI生成场景配置版本（每次配置变更生成一版快照，发布与回滚都基于快照）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Table(value = "sys_ai_scene_version", comment = "AI生成场景配置版本（配置变更快照，供发布与回滚）")
@TableIndex(name = "idx_ai_scene_version_key", fields = {"sceneKey", "version"}, comment = "按场景键+版本号读取版本")
@TableIndex(name = "idx_ai_scene_version_scene", fields = {"sceneId", "version"}, comment = "按场景id+版本号读取版本")
@EasyAlias("aiSceneVersion")
@EntityFileProxy
public class SysAiSceneVersionEntity extends CompEntity implements ProxyEntityAvailable<SysAiSceneVersionEntity, SysAiSceneVersionEntityProxy> {
    /**
     * 场景id（对应 sys_ai_scene.id）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "场景id（对应 sys_ai_scene.id）")
    private Long sceneId;
    /**
     * 场景键快照（场景键变更后仍可按键追溯历史版本）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "场景键快照（场景键变更后仍可按键追溯）")
    private String sceneKey;
    /**
     * 版本号（同一场景内从1开始递增）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "版本号（同一场景内从1开始递增）")
    private Integer version;
    /**
     * 版本状态（DRAFT=草稿，PUBLISHED=已发布，ARCHIVED=已归档）
     */
    @Column(conversion = EasyQueryEnumStringConverter.class)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "版本状态（DRAFT/PUBLISHED/ARCHIVED）")
    private AiSceneStatusEnum status;
    /**
     * 配置快照（JSON，含模型/提示词/预算/工具白名单/策略覆盖）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "配置快照（JSON）")
    private String snapshot;
}
