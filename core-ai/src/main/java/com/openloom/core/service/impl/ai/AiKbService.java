package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.ai.AiKbQuery;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.SysAiAppEntity;
import com.openloom.core.domain.ai.SysAiAppKbEntity;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbChunkImageEntity;
import com.openloom.core.domain.ai.SysAiKbDTO;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.SysAiKbListDTO;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.proxy.SysAiKbEntityProxy;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiDocProcessService;
import com.openloom.core.service.ai.IAiKbDocService;
import com.openloom.core.service.ai.IAiKbService;
import com.openloom.core.service.ai.IAiModelService;
import com.openloom.core.service.ai.IAiVectorIndexService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;
import java.util.Objects;

/**
 * AI知识库服务
 */
@XSlf4j
@Component
@Valid
public class AiKbService extends BaseService<SysAiKbEntity, SysAiKbEntityProxy> implements IAiKbService, TableSyncProvider {
    @Inject
    protected IAiModelService aiModelService;
    @Inject
    protected IAiKbDocService aiKbDocService;
    @Inject
    protected IAiDocProcessService aiDocProcessService;
    @Inject
    protected IAiVectorIndexService aiVectorIndexService;
    private final String businessName = "AI知识库";
    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiKbEntity.class, SysAiKbChunkEntity.class, SysAiKbChunkImageEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Cache(key = CacheKey.AI_KB + "${id}", seconds = 3600, tags = CacheKey.AI_KB_TAG)
    @Nullable
    public SysAiKbDTO getDtoById(Long id) {
        if (id == null) {
            return null;
        }
        return queryById(id, SysAiKbDTO.class);
    }

    @Override
    public @NonNull EasyPageResult<SysAiKbListDTO> getPageList(AiKbQuery query) {
        return query(aiKb -> aiKb.name().like(query.getName()))
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysAiKbListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public @NonNull List<LabelValue> getLabelValueList() {
        return query().orderBy(aiKb -> aiKb.name().asc())
                .select(SysAiKbListDTO.class)
                .toList()
                .stream()
                .map(aiKb -> new LabelValue(aiKb.getName(), aiKb.getId().toString()))
                .toList();
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_KB_TAG)
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    @Transaction
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiKbDTO dto) {
        if (query(aiKb -> aiKb.name().eq(dto.getName())).any()) {
            throw new ArgumentException("知识库名称[" + dto.getName() + "]已存在");
        }
        checkChunkConfig(dto);
        var model = checkEmbeddingModel(dto.getEmbeddingModelId());
        var entity = dto.toEntity();
        entity.setDim(model.getDim());
        entity.setVectorRev(0);
        insert(entity);
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_KB_TAG)
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    @Transaction
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiKbDTO dto) {
        AssertUtils.notNull(dto.getId(), "id不能为空");
        if (query(aiKb -> {
            aiKb.id().ne(dto.getId());
            aiKb.name().eq(dto.getName());
        }).any()) {
            throw new ArgumentException("知识库名称[" + dto.getName() + "]已存在");
        }
        var dbEntity = queryById(dto.getId());
        AssertUtils.notNull(dbEntity, "知识库ID[" + dto.getId() + "]不存在");
        checkChunkConfig(dto);
        var model = checkEmbeddingModel(dto.getEmbeddingModelId());
        var entity = dto.toEntity();
        entity.setDim(model.getDim());
        updatable(entity).executeRows();
        // 向量化模型或分块参数变更后，已编码内容与配置不一致，需整体重新编码；提交后再触发，异步线程才能读到新配置
        var needReencode = !Objects.equals(dbEntity.getEmbeddingModelId(), dto.getEmbeddingModelId())
                || !Objects.equals(dbEntity.getChunkSize(), dto.getChunkSize())
                || !Objects.equals(dbEntity.getChunkOverlap(), dto.getChunkOverlap());
        if (needReencode) {
            afterTranCommit(() -> aiDocProcessService.triggerKbReencode(dto.getId()));
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_KB_TAG)
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        var appIds = db.queryable(SysAiAppKbEntity.class)
                .where(appKb -> appKb.kbId().in(ids))
                .selectColumn(appKb -> appKb.appId())
                .toList();
        var appNames = appIds.isEmpty() ? List.<String>of() : db.queryable(SysAiAppEntity.class)
                .where(app -> app.id().in(appIds))
                .selectColumn(app -> app.name())
                .toList();
        AssertUtils.isEmpty(appNames, "应用[" + joinNames(appNames) + "]正在引用要删除的知识库，无法删除");
        // 删除前记录快照文件，提交后释放（提交后kb行已删除，引用检查才能排除自身）
        var indexFileIds = db.queryable(SysAiKbEntity.class)
                .where(kb -> kb.id().in(ids))
                .where(kb -> kb.indexFileId().isNotNull())
                .selectColumn(kb -> kb.indexFileId())
                .toList();
        // 级联删除库内文档（含编码数据与内存索引释放）
        ids.forEach(aiKbDocService::deleteByKb);
        deleteByIds(ids);
        afterTranCommit(() -> indexFileIds.forEach(aiVectorIndexService::releaseSnapshotFile));
    }

    /**
     * 校验分块参数（重叠必须小于块大小）
     *
     * @param dto 知识库配置
     */
    private void checkChunkConfig(SysAiKbDTO dto) {
        AssertUtils.notNull(dto.getChunkSize(), "分块大小不能为空");
        AssertUtils.notNull(dto.getChunkOverlap(), "分块重叠字符数不能为空");
        AssertUtils.isTrue(dto.getChunkOverlap() < dto.getChunkSize(), "分块重叠字符数必须小于分块大小");
    }

    /**
     * 校验向量化模型（必须存在、为EMBEDDING类型且已配置向量维度）
     *
     * @param embeddingModelId 向量化模型id
     * @return 向量化模型实体
     */
    private SysAiModelEntity checkEmbeddingModel(Long embeddingModelId) {
        AssertUtils.notNull(embeddingModelId, "向量化模型不能为空");
        var model = aiModelService.getById(embeddingModelId);
        AssertUtils.notNull(model, "向量化模型不存在");
        AssertUtils.isTrue(model.getType() == AiModelTypeEnum.EMBEDDING, "所选模型不是向量化模型");
        AssertUtils.notNull(model.getDim(), "向量化模型未配置向量维度");
        return model;
    }

    /**
     * 拼接名称列表用于错误提示（超过5个时只展示前5个）
     *
     * @param names 名称列表
     * @return 拼接后的文本
     */
    private String joinNames(List<String> names) {
        var size = names.size();
        var shown = size > 5 ? names.stream().limit(5).toList() : names;
        return String.join("，", shown) + (size > 5 ? "等" + size + "个" : "");
    }
}
