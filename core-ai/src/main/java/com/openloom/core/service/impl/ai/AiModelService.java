package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.ai.EmbeddingRequest;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AiUtils;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.AiModelQuery;
import com.openloom.core.domain.ai.AiModelTypeEnum;
import com.openloom.core.domain.ai.SysAiAppEntity;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.SysAiModelDTO;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.SysAiModelListDTO;
import com.openloom.core.domain.ai.proxy.SysAiModelEntityProxy;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiModelService;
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
 * AI模型配置服务
 */
@XSlf4j
@Component
@Valid
public class AiModelService extends BaseService<SysAiModelEntity, SysAiModelEntityProxy> implements IAiModelService, TableSyncProvider {
    @Inject
    protected AiUpstreamService upstreamService;
    private final String businessName = "AI模型";
    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiModelEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Nullable
    public SysAiModelEntity getById(Long id) {
        return queryById(id);
    }

    @Override
    @Cache(key = CacheKey.AI_MODEL + "${id}", seconds = 3600, tags = CacheKey.AI_MODEL_TAG)
    @Nullable
    public SysAiModelDTO getDtoById(Long id) {
        if (id == null) {
            return null;
        }
        return query(aiModel -> aiModel.id().eq(id))
                .select(aiModel -> Select.of(SysAiModelDTO.class, aiModel.FETCHER.allFieldsExclude(aiModel.apiKey())))
                .firstOrNull();
    }

    @Override
    public @NonNull EasyPageResult<SysAiModelListDTO> getPageList(AiModelQuery query) {
        return query(aiModel -> {
            aiModel.name().like(query.getName());
            aiModel.type().eq(query.getType());
            aiModel.enabled().eq(query.getEnabled());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(aiModel -> Select.of(SysAiModelListDTO.class, aiModel.FETCHER.allFieldsExclude(aiModel.apiKey())))
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public @NonNull List<LabelValue> getLabelValueList(AiModelTypeEnum type) {
        return query(aiModel -> {
            aiModel.enabled().eq(true);
            aiModel.type().eq(type);
        }).orderBy(aiModel -> aiModel.name().asc())
                .select(aiModel -> Select.of(SysAiModelListDTO.class, aiModel.FETCHER.allFieldsExclude(aiModel.apiKey())))
                .toList()
                .stream()
                .map(aiModel -> new LabelValue(aiModel.getName(), aiModel.getId().toString()))
                .toList();
    }

    @Override
    public void test(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        var entity = buildTestEntity(dto);
        if (entity.getType() == AiModelTypeEnum.EMBEDDING) {
            var request = new EmbeddingRequest();
            request.setModel(entity.getModelName());
            request.setInput(List.of("你好"));
            var response = upstreamService.embedding(entity, request);
            var data = response == null ? null : response.getData();
            AssertUtils.isTrue(data != null && !data.isEmpty() && ListUtils.isNotEmpty(data.getFirst().getEmbedding()),
                    "模型未返回向量数据，请检查模型标识与接口地址");
            //配置维度必须与模型实际输出一致（向量请求不传dimensions，返回即原生维度），填错会致编码与检索维度错乱；报错文案带出实际维度供修正
            var actualDim = data.getFirst().getEmbedding().size();
            AssertUtils.isTrue(entity.getDim() != null, "向量维度不能为空，模型实际输出维度为[" + actualDim + "]");
            AssertUtils.isTrue(entity.getDim() == actualDim,
                    "模型实际输出维度为[" + actualDim + "]，与配置的[" + entity.getDim() + "]不一致，请修改向量维度后重试");
        } else {
            var request = AiUtils.buildTextRequest("你好", entity.getModelName());
            var response = upstreamService.chat(entity, request);
            AssertUtils.isTrue(response != null && ListUtils.isNotEmpty(response.getChoices()),
                    "模型未返回对话结果，请检查模型标识与接口地址");
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_MODEL_TAG)
    @Lock(value = LockKey.AI_MODEL_EDIT, name = businessName)
    @Transaction
    public void add(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        if (query(aiModel -> aiModel.name().eq(dto.getName())).any()) {
            throw new ArgumentException("模型名称[" + dto.getName() + "]已存在");
        }
        insert(dto.toEntity());
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_MODEL_TAG + "," + CacheKey.AI_KB_TAG)
    @Lock(value = LockKey.AI_MODEL_EDIT, name = businessName)
    @Transaction
    public void update(@Validated @NotNull(message = "参数不能为null") SysAiModelDTO dto) {
        if (dto.getId() == null) {
            throw new ArgumentException("id不能为空");
        }
        if (query(aiModel -> {
            aiModel.id().ne(dto.getId());
            aiModel.name().eq(dto.getName());
        }).any()) {
            throw new ArgumentException("模型名称[" + dto.getName() + "]已存在");
        }
        var dbEntity = queryById(dto.getId());
        AssertUtils.notNull(dbEntity, "模型ID[" + dto.getId() + "]不存在");
        checkCriticalFields(dbEntity, dto);
        updatable(dto.toEntity())
                .setIgnoreColumns(StringUtils.isEmpty(dto.getApiKey()), aiModel -> aiModel.apiKey())
                .executeRows();
    }

    @Override
    @CacheRemove(tags = CacheKey.AI_MODEL_TAG)
    @Lock(value = LockKey.AI_MODEL_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        var kbNames = db.queryable(SysAiKbEntity.class)
                .where(aiKb -> aiKb.embeddingModelId().in(ids))
                .selectColumn(aiKb -> aiKb.name())
                .toList();
        AssertUtils.isEmpty(kbNames, "知识库[" + joinNames(kbNames) + "]正在引用要删除的模型，无法删除");
        var appNames = db.queryable(SysAiAppEntity.class)
                .where(aiApp -> aiApp.modelId().in(ids))
                .selectColumn(aiApp -> aiApp.name())
                .toList();
        AssertUtils.isEmpty(appNames, "应用[" + joinNames(appNames) + "]正在引用要删除的模型，无法删除");
        deleteByIds(ids);
    }

    /**
     * 校验模型关键字段可修改性：类型不可变更；向量化模型的标识/维度在知识库已有编码数据时不可变更，
     * 无编码数据时允许变更并同步引用知识库的维度快照
     *
     * @param dbEntity 库中现有模型
     * @param dto      更新入参
     */
    private void checkCriticalFields(SysAiModelEntity dbEntity, SysAiModelDTO dto) {
        AssertUtils.isTrue(dbEntity.getType() == dto.getType(), "模型类型不可修改");
        if (dbEntity.getType() != AiModelTypeEnum.EMBEDDING) {
            return;
        }
        var nameChanged = !Objects.equals(dbEntity.getModelName(), dto.getModelName());
        var dimChanged = !Objects.equals(dbEntity.getDim(), dto.getDim());
        if (!nameChanged && !dimChanged) {
            return;
        }
        var kbs = db.queryable(SysAiKbEntity.class)
                .where(aiKb -> aiKb.embeddingModelId().eq(dto.getId()))
                .toList();
        if (kbs.isEmpty()) {
            return;
        }
        //模型标识/维度变更后向量空间与存量数据失配，须全量重新编码：已有编码数据时直接拦截（规避隐式大规模重编码），无数据时仅同步知识库维度快照
        var kbIds = kbs.stream().map(SysAiKbEntity::getId).toList();
        var hasChunk = db.queryable(SysAiKbChunkEntity.class)
                .where(aiKbChunk -> aiKbChunk.kbId().in(kbIds))
                .any();
        AssertUtils.isFalse(hasChunk, "知识库[" + joinNames(kbs.stream().map(SysAiKbEntity::getName).toList())
                + "]已有编码数据，无法修改模型标识或向量维度；如需更换请新建模型，并在知识库中更换（更换后自动重新编码）");
        if (dimChanged) {
            db.updatable(SysAiKbEntity.class)
                    .setColumns(aiKb -> aiKb.dim().set(dto.getDim()))
                    .where(aiKb -> aiKb.embeddingModelId().eq(dto.getId()))
                    .executeRows();
        }
    }

    /**
     * 构建用于连通性测试的模型实体（apiKey为空且id非空时使用已保存的密钥）
     *
     * @param dto 模型配置
     * @return 模型实体
     */
    private SysAiModelEntity buildTestEntity(SysAiModelDTO dto) {
        AssertUtils.notNull(dto.getType(), "模型类型不能为空");
        AssertUtils.notEmpty(dto.getBaseUrl(), "接口基础地址不能为空");
        AssertUtils.notEmpty(dto.getModelName(), "模型标识不能为空");
        var entity = dto.toEntity();
        if (StringUtils.isEmpty(entity.getApiKey()) && dto.getId() != null) {
            var dbEntity = queryById(dto.getId());
            AssertUtils.notNull(dbEntity, "模型ID[" + dto.getId() + "]不存在");
            entity.setApiKey(dbEntity.getApiKey());
        }
        return entity;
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
