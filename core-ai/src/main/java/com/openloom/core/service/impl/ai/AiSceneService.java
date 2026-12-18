package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.ai.AiSceneQuery;
import com.openloom.core.domain.ai.AiSceneSnapshotDTO;
import com.openloom.core.domain.ai.AiSceneStatusEnum;
import com.openloom.core.domain.ai.AiSceneVersionListDTO;
import com.openloom.core.domain.ai.AiSceneVersionOpDTO;
import com.openloom.core.domain.ai.SysAiSceneDTO;
import com.openloom.core.domain.ai.SysAiSceneEntity;
import com.openloom.core.domain.ai.SysAiSceneListDTO;
import com.openloom.core.domain.ai.SysAiSceneVersionEntity;
import com.openloom.core.domain.ai.proxy.SysAiSceneEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiSceneService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * AI生成场景配置服务
 */
@XSlf4j
@Component
@Valid
public class AiSceneService extends BaseService<SysAiSceneEntity, SysAiSceneEntityProxy> implements IAiSceneService, TableSyncProvider {
    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiSceneEntity.class, SysAiSceneVersionEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public EasyPageResult<SysAiSceneListDTO> getPageList(AiSceneQuery query) {
        var page = query(scene -> {
            scene.sceneKey().like(query.getSceneKey());
            scene.name().like(query.getName());
            scene.enabled().eq(query.getEnabled());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(scene -> Select.of(SysAiSceneListDTO.class,
                        scene.FETCHER.allFieldsExclude(scene.systemPrompt(), scene.policyJson())))
                .toPageResult(query.getPageNum(), query.getPageSize());
        fillVersionInfo(page.getData());
        return page;
    }

    /**
     * 回填列表的版本三态信息（生效版本 / 最新版本 / 是否有草稿）
     *
     * @param rows 当前页场景数据
     */
    private void fillVersionInfo(List<SysAiSceneListDTO> rows) {
        if (ListUtils.isEmpty(rows)) {
            return;
        }
        var sceneIds = rows.stream().map(SysAiSceneListDTO::getId).filter(Objects::nonNull).toList();
        if (sceneIds.isEmpty()) {
            return;
        }
        var versions = db.queryable(SysAiSceneVersionEntity.class)
                .where(version -> version.sceneId().in(sceneIds))
                .select(SysAiSceneVersionEntity.class)
                .toList();
        Map<Long, List<SysAiSceneVersionEntity>> grouped = versions.stream()
                .filter(item -> item.getSceneId() != null)
                .collect(Collectors.groupingBy(SysAiSceneVersionEntity::getSceneId));
        for (var row : rows) {
            var items = grouped.getOrDefault(row.getId(), List.of());
            var latest = 0;
            Integer published = null;
            var hasDraft = false;
            for (var item : items) {
                var value = item.getVersion() == null ? 0 : item.getVersion();
                if (value > latest) {
                    latest = value;
                }
                if (item.getStatus() == AiSceneStatusEnum.PUBLISHED && (published == null || value > published)) {
                    published = value;
                }
            }
            for (var item : items) {
                var value = item.getVersion() == null ? 0 : item.getVersion();
                if (value == latest && item.getStatus() == AiSceneStatusEnum.DRAFT) {
                    hasDraft = true;
                    break;
                }
            }
            row.setLatestVersion(latest);
            row.setPublishedVersion(published);
            row.setHasDraft(hasDraft);
        }
    }

    @Override
    @Nullable
    public SysAiSceneDTO getDtoById(Long id) {
        if (id == null) {
            return null;
        }
        return query(scene -> scene.id().eq(id))
                .select(SysAiSceneDTO.class)
                .firstOrNull();
    }

    @Override
    @Nullable
    public SysAiSceneEntity getEnabledByKey(String sceneKey) {
        if (sceneKey == null || sceneKey.isBlank()) {
            return null;
        }
        return query(scene -> {
            scene.sceneKey().eq(sceneKey);
            scene.enabled().eq(true);
        }).firstOrNull();
    }

    @Override
    @Transaction
    public void add(SysAiSceneDTO dto) {
        if (query(scene -> scene.sceneKey().eq(dto.getSceneKey())).any()) {
            throw new ArgumentException("场景键[" + dto.getSceneKey() + "]已存在");
        }
        var entity = dto.toEntity();
        entity.setId(IdUtils.getId());
        //新建即视为已发布，保持升级前的“新建场景立即可用”行为
        entity.setVersion(1);
        entity.setStatus(AiSceneStatusEnum.PUBLISHED);
        insert(entity);
        writeVersion(entity, 1, AiSceneStatusEnum.PUBLISHED, null);
    }

    @Override
    @Transaction
    public void update(SysAiSceneDTO dto) {
        if (dto.getId() == null) {
            throw new ArgumentException("id不能为空");
        }
        if (query(scene -> {
            scene.id().ne(dto.getId());
            scene.sceneKey().eq(dto.getSceneKey());
        }).any()) {
            throw new ArgumentException("场景键[" + dto.getSceneKey() + "]已存在");
        }
        var current = queryById(dto.getId());
        AssertUtils.notNull(current, "场景ID[" + dto.getId() + "]不存在");
        var nextVersion = latestVersion(dto.getId()) + 1;
        //显式列更新：避免出参DTO携带的创建时间等审计字段被回写覆盖
        updatable(scene -> scene.id().eq(dto.getId()))
                .setColumns(scene -> {
                    scene.sceneKey().set(dto.getSceneKey());
                    scene.name().set(dto.getName());
                    scene.description().set(dto.getDescription());
                    scene.modelId().set(dto.getModelId());
                    scene.systemPrompt().set(dto.getSystemPrompt());
                    scene.maxSteps().set(dto.getMaxSteps());
                    scene.maxTokensPerRun().set(dto.getMaxTokensPerRun());
                    scene.toolWhitelist().set(dto.getToolWhitelist());
                    scene.policyJson().set(dto.getPolicyJson());
                    if (dto.getEnabled() != null) {
                        scene.enabled().set(dto.getEnabled());
                    }
                    scene.version().set(nextVersion);
                    scene.status().set(AiSceneStatusEnum.DRAFT);
                })
                .executeRows();
        writeVersion(queryById(dto.getId()), nextVersion, AiSceneStatusEnum.DRAFT, null);
    }

    @Override
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        deleteByIds(ids);
    }

    @Override
    public void setEnabled(Long id, Boolean enabled) {
        AssertUtils.notNull(id, "场景id不能为空");
        AssertUtils.notNull(enabled, "启用状态不能为空");
        AssertUtils.isTrue(updatable(scene -> scene.id().eq(id))
                .setColumns(scene -> scene.enabled().set(enabled))
                .executeRows() > 0, "场景ID[" + id + "]不存在");
    }

    @Override
    public List<AiSceneVersionListDTO> getVersionList(Long id) {
        var scene = queryById(id);
        AssertUtils.notNull(scene, "场景ID[" + id + "]不存在");
        var list = db.queryable(SysAiSceneVersionEntity.class)
                .where(version -> version.sceneId().eq(id))
                .orderBy(version -> version.version().desc())
                .select(AiSceneVersionListDTO.class)
                .toList();
        var published = publishedVersion(id);
        list.forEach(item -> item.setCurrent(Objects.equals(item.getVersion(), published)));
        return list;
    }

    @Override
    @Transaction
    public void publish(AiSceneVersionOpDTO dto) {
        var scene = queryById(dto.getId());
        AssertUtils.notNull(scene, "场景ID[" + dto.getId() + "]不存在");
        Integer targetVersion = dto.getVersion();
        if (targetVersion == null) {
            //未指定版本：无版本记录时按当前配置生成首个版本；已有版本记录时发布最新版本（即最新草稿）
            var latest = latestVersion(dto.getId());
            if (latest == 0) {
                targetVersion = 1;
                writeVersion(scene, targetVersion, AiSceneStatusEnum.PUBLISHED, null);
            } else {
                targetVersion = latest;
                var latestEntity = getVersionEntity(dto.getId(), latest);
                AssertUtils.notNull(latestEntity, "版本[" + latest + "]不存在");
                AssertUtils.isTrue(latestEntity.getStatus() != AiSceneStatusEnum.PUBLISHED,
                        "当前已是最新发布版本 v" + latest + "，无需重复发布");
            }
        }
        var publishVersion = targetVersion;
        var target = getVersionEntity(dto.getId(), publishVersion);
        var snapshot = readSnapshot(target);
        AssertUtils.notNull(snapshot, "版本[" + publishVersion + "]快照不可用，无法发布");
        //发布指针唯一：同场景其它已发布版本归档
        db.updatable(SysAiSceneVersionEntity.class)
                .where(version -> {
                    version.sceneId().eq(dto.getId());
                    version.status().eq(AiSceneStatusEnum.PUBLISHED);
                    version.version().ne(publishVersion);
                })
                .setColumns(version -> version.status().set(AiSceneStatusEnum.ARCHIVED))
                .executeRows();
        db.updatable(SysAiSceneVersionEntity.class)
                .where(version -> {
                    version.sceneId().eq(dto.getId());
                    version.version().eq(publishVersion);
                })
                .setColumns(version -> version.status().set(AiSceneStatusEnum.PUBLISHED))
                .executeRows();
        applySnapshot(dto.getId(), snapshot, publishVersion, AiSceneStatusEnum.PUBLISHED);
    }

    @Override
    @Transaction
    public void rollback(AiSceneVersionOpDTO dto) {
        AssertUtils.notNull(dto.getVersion(), "参数[版本号]不能为空");
        var scene = queryById(dto.getId());
        AssertUtils.notNull(scene, "场景ID[" + dto.getId() + "]不存在");
        var target = getVersionEntity(dto.getId(), dto.getVersion());
        var snapshot = readSnapshot(target);
        AssertUtils.notNull(snapshot, "版本[" + dto.getVersion() + "]快照不可用，无法回滚");
        //回滚不覆盖历史：把旧快照写成新版本草稿，需再发布才对外生效
        var nextVersion = latestVersion(dto.getId()) + 1;
        applySnapshot(dto.getId(), snapshot, nextVersion, AiSceneStatusEnum.DRAFT);
        writeVersion(queryById(dto.getId()), nextVersion, AiSceneStatusEnum.DRAFT, snapshot);
    }

    @Override
    @Nullable
    public AiSceneSnapshotDTO getPublishedSnapshot(Long sceneId) {
        var published = getPublishedVersion(sceneId);
        return published == null ? null : readSnapshot(published);
    }

    /**
     * 查询场景当前已发布版本实体
     *
     * @param sceneId 场景id
     * @return 已发布版本实体，无发布版本时返回 null
     */
    @Nullable
    private SysAiSceneVersionEntity getPublishedVersion(Long sceneId) {
        if (sceneId == null) {
            return null;
        }
        return db.queryable(SysAiSceneVersionEntity.class)
                .where(version -> {
                    version.sceneId().eq(sceneId);
                    version.status().eq(AiSceneStatusEnum.PUBLISHED);
                })
                .orderBy(version -> version.version().desc())
                .firstOrNull();
    }

    /**
     * 查询场景在版本表中的最大版本号
     *
     * @param sceneId 场景id
     * @return 最大版本号，无版本记录时返回0
     */
    private int latestVersion(Long sceneId) {
        var entity = db.queryable(SysAiSceneVersionEntity.class)
                .where(version -> version.sceneId().eq(sceneId))
                .orderBy(version -> version.version().desc())
                .firstOrNull();
        return entity == null || entity.getVersion() == null ? 0 : entity.getVersion();
    }

    /**
     * 查询场景当前生效的已发布版本号
     *
     * @param sceneId 场景id
     * @return 已发布版本号，无已发布版本时返回null
     */
    @Nullable
    private Integer publishedVersion(Long sceneId) {
        var entity = getPublishedVersion(sceneId);
        return entity == null ? null : entity.getVersion();
    }

    /**
     * 写入一条版本快照
     *
     * @param scene    场景实体（已含最新配置）
     * @param version  版本号
     * @param status   版本状态
     * @param override 指定快照（为空时按场景当前配置生成）
     */
    private void writeVersion(SysAiSceneEntity scene, int version, AiSceneStatusEnum status, @Nullable AiSceneSnapshotDTO override) {
        var entity = new SysAiSceneVersionEntity();
        entity.setId(IdUtils.getId());
        entity.setSceneId(scene.getId());
        entity.setSceneKey(scene.getSceneKey());
        entity.setVersion(version);
        entity.setStatus(status);
        entity.setSnapshot(JsonUtils.serialize(override != null ? override : toSnapshot(scene)));
        db.insertable(entity).executeRows();
    }

    /**
     * 把快照写回场景当前配置
     *
     * @param sceneId  场景id
     * @param snapshot 配置快照
     * @param version  目标版本号
     * @param status   目标状态
     */
    private void applySnapshot(Long sceneId, AiSceneSnapshotDTO snapshot, int version, AiSceneStatusEnum status) {
        updatable(scene -> scene.id().eq(sceneId))
                .setColumns(scene -> {
                    scene.modelId().set(snapshot.getModelId());
                    scene.systemPrompt().set(snapshot.getSystemPrompt());
                    scene.maxSteps().set(snapshot.getMaxSteps());
                    scene.maxTokensPerRun().set(snapshot.getMaxTokensPerRun());
                    scene.toolWhitelist().set(snapshot.getToolWhitelist());
                    scene.policyJson().set(snapshot.getPolicyJson());
                    scene.version().set(version);
                    scene.status().set(status);
                })
                .executeRows();
    }

    /**
     * 按场景id与版本号取版本实体
     *
     * @param sceneId 场景id
     * @param version 版本号
     * @return 版本实体
     */
    private SysAiSceneVersionEntity getVersionEntity(Long sceneId, Integer version) {
        var entity = db.queryable(SysAiSceneVersionEntity.class)
                .where(item -> {
                    item.sceneId().eq(sceneId);
                    item.version().eq(version);
                })
                .firstOrNull();
        AssertUtils.notNull(entity, "版本[" + version + "]不存在");
        return entity;
    }

    /**
     * 从版本实体解析快照
     *
     * @param version 版本实体
     * @return 配置快照，解析失败时返回 null
     */
    @Nullable
    private AiSceneSnapshotDTO readSnapshot(SysAiSceneVersionEntity version) {
        if (version.getSnapshot() == null || version.getSnapshot().isBlank()) {
            return null;
        }
        try {
            AiSceneSnapshotDTO snapshot = JsonUtils.deserialize(version.getSnapshot(), AiSceneSnapshotDTO.class);
            if (snapshot != null) {
                snapshot.setVersion(version.getVersion());
            }
            return snapshot;
        } catch (Exception e) {
            log.warn("场景[{}]版本[{}]快照解析失败", version.getSceneKey(), version.getVersion(), e);
            return null;
        }
    }

    /**
     * 按场景当前配置生成快照
     *
     * @param scene 场景实体
     * @return 配置快照
     */
    private AiSceneSnapshotDTO toSnapshot(SysAiSceneEntity scene) {
        var snapshot = new AiSceneSnapshotDTO();
        snapshot.setModelId(scene.getModelId());
        snapshot.setSystemPrompt(scene.getSystemPrompt());
        snapshot.setMaxSteps(scene.getMaxSteps());
        snapshot.setMaxTokensPerRun(scene.getMaxTokensPerRun());
        snapshot.setToolWhitelist(scene.getToolWhitelist());
        snapshot.setPolicyJson(scene.getPolicyJson());
        return snapshot;
    }
}
