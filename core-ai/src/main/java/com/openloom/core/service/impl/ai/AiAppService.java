package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.DbLock;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.ai.AiAppQuery;
import com.openloom.core.domain.ai.AiAppStatusEnum;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.SysAiAppDTO;
import com.openloom.core.domain.ai.SysAiAppEntity;
import com.openloom.core.domain.ai.SysAiAppKbEntity;
import com.openloom.core.domain.ai.SysAiAppListDTO;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.proxy.SysAiAppEntityProxy;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiAppService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * AI应用服务
 */
@XSlf4j
@Component
@Valid
public class AiAppService extends BaseService<SysAiAppEntity, SysAiAppEntityProxy> implements IAiAppService, TableSyncProvider {
    private final String businessName = "AI应用";
    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiAppEntity.class, SysAiAppKbEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Cache(key = CacheKey.AI_APP + "${id}", seconds = 3600, tags = CacheKey.AI_APP_TAG)
    @Nullable
    public SysAiAppDTO getDtoById(Long id) {
        if (id == null) {
            return null;
        }
        var dto = query(aiApp -> aiApp.id().eq(id)).select(SysAiAppDTO.class).firstOrNull();
        if (dto != null) {
            dto.setKbIds(db.queryable(SysAiAppKbEntity.class)
                    .where(aiAppKb -> aiAppKb.appId().eq(id))
                    .orderBy(aiAppKb -> aiAppKb.seq().asc())
                    .selectColumn(aiAppKb -> aiAppKb.kbId())
                    .toList());
        }
        return dto;
    }

    @Override
    public @NonNull EasyPageResult<SysAiAppListDTO> getPageList(AiAppQuery query) {
        return query(aiApp -> {
            aiApp.name().like(query.getName());
            aiApp.status().eq(query.getStatus());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysAiAppListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    @Cache(key = CacheKey.AI_APP + "published", seconds = 3600, tags = CacheKey.AI_APP_TAG)
    public @NonNull List<LabelValue> getPublishedList() {
        return query(aiApp -> aiApp.status().eq(AiAppStatusEnum.PUBLISHED))
                .orderBy(aiApp -> aiApp.name().asc())
                .select(SysAiAppListDTO.class)
                .toList()
                .stream()
                .map(aiApp -> new LabelValue(aiApp.getName(), aiApp.getId().toString()))
                .toList();
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_APP_TAG)
    @Lock(value = LockKey.AI_APP_EDIT, name = businessName)
    @Transaction
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiAppDTO dto) {
        if (query(aiApp -> aiApp.name().eq(dto.getName())).any()) {
            throw new ArgumentException("应用名称[" + dto.getName() + "]已存在");
        }
        checkModel(dto.getModelId());
        var entity = dto.toEntity();
        entity.setStatus(AiAppStatusEnum.DRAFT);
        insert(entity);
        saveKbRefs(entity.getId(), dto.getKbIds());
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_APP_TAG)
    @Lock(value = LockKey.AI_APP_EDIT, name = businessName)
    @Transaction
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiAppDTO dto) {
        if (dto.getId() == null) {
            throw new ArgumentException("id不能为空");
        }
        if (query(aiApp -> {
            aiApp.id().ne(dto.getId());
            aiApp.name().eq(dto.getName());
        }).any()) {
            throw new ArgumentException("应用名称[" + dto.getName() + "]已存在");
        }
        var dbEntity = queryById(dto.getId());
        AssertUtils.notNull(dbEntity, "应用ID[" + dto.getId() + "]不存在");
        checkModel(dto.getModelId());
        updatable(dto.toEntity()).executeRows();
        if (dto.getKbIds() != null) {
            saveKbRefs(dto.getId(), dto.getKbIds());
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_APP_TAG)
    @Lock(value = LockKey.AI_APP_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        db.deletable(SysAiAppKbEntity.class)
                .where(aiAppKb -> aiAppKb.appId().in(ids))
                .executeRows();
        deleteByIds(ids);
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_APP_TAG)
    @Lock(value = LockKey.AI_APP_EDIT, name = businessName)
    @Transaction
    public void publish(@NotNull(message = "应用ID不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "应用ID[" + id + "]不存在");
        var model = checkModel(entity.getModelId());
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getEnabled()), "应用关联的对话模型未启用，无法发布");
        updatable().setColumns(aiApp -> aiApp.status().set(AiAppStatusEnum.PUBLISHED))
                .whereById(id)
                .executeRows();
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_APP_TAG)
    @Lock(value = LockKey.AI_APP_EDIT, name = businessName)
    @Transaction
    public void unpublish(@NotNull(message = "应用ID不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "应用ID[" + id + "]不存在");
        updatable().setColumns(aiApp -> aiApp.status().set(AiAppStatusEnum.DRAFT))
                .whereById(id)
                .executeRows();
    }

    /**
     * 校验对话模型（存在且为对话类型）
     *
     * @param modelId 模型ID
     * @return 模型实体
     */
    private SysAiModelEntity checkModel(Long modelId) {
        var model = db.queryable(SysAiModelEntity.class).whereById(modelId).firstOrNull();
        AssertUtils.notNull(model, "对话模型不存在");
        AssertUtils.isTrue(model.getType() == AiModelTypeEnum.DIALOG, "必须选择对话类型的模型");
        return model;
    }

    /**
     * 重建应用与知识库的关联关系（先删后插，顺序即seq）
     *
     * @param appId 应用ID
     * @param kbIds 知识库ID列表
     */
    private void saveKbRefs(Long appId, List<Long> kbIds) {
        db.deletable(SysAiAppKbEntity.class)
                .where(aiAppKb -> aiAppKb.appId().eq(appId))
                .executeRows();
        if (ListUtils.isEmpty(kbIds)) {
            return;
        }
        var distinctKbIds = kbIds.stream().distinct().toList();
        var existsCount = db.queryable(SysAiKbEntity.class).whereByIds(distinctKbIds).count();
        AssertUtils.isTrue(existsCount == distinctKbIds.size(), "选择的知识库中存在无效的数据，请刷新后重试");
        var refs = new ArrayList<SysAiAppKbEntity>();
        for (var i = 0; i < distinctKbIds.size(); i++) {
            var ref = new SysAiAppKbEntity();
            ref.setAppId(appId);
            ref.setKbId(distinctKbIds.get(i));
            ref.setSeq(i);
            refs.add(ref);
        }
        db.insertable(refs).executeRows();
    }
}
