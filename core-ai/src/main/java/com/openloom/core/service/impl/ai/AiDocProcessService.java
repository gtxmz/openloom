package com.openloom.core.service.impl.ai;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.domain.ai.EmbeddingRequest;
import com.openloom.common.domain.ai.EmbeddingResponse;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.ai.AiDocStatusEnum;
import com.openloom.core.domain.ai.AiImageSourceEnum;
import com.openloom.core.domain.ai.ParsedDoc;
import com.openloom.core.domain.ai.SplitChunk;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbChunkImageEntity;
import com.openloom.core.domain.ai.SysAiKbDocEntity;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.SysAiModelEntity;
import com.openloom.core.domain.ai.proxy.SysAiKbDocEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiDocProcessService;
import com.openloom.core.service.ai.IAiModelService;
import com.openloom.core.service.ai.IAiVectorIndexService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VectorCodec;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * AI文档编码处理服务
 */
@XSlf4j
@Component
@Valid
public class AiDocProcessService extends BaseService<SysAiKbDocEntity, SysAiKbDocEntityProxy> implements IAiDocProcessService {
    /**
     * 单次向量化请求的块数上限
     */
    private static final int EMBED_BATCH_SIZE = 16;
    /**
     * 向量化请求失败后的最大重试次数（首次之外的额外尝试次数）
     */
    private static final int EMBED_MAX_RETRY = 2;
    /**
     * 批量写库的单批行数上限
     */
    private static final int INSERT_BATCH_SIZE = 500;
    /**
     * 按id in条件删除操作的单批数量上限（避免in列表过长）
     */
    private static final int DELETE_BATCH_SIZE = 500;
    /**
     * 未配置编码并发数时的默认并发
     */
    private static final int DEFAULT_ENCODE_CONCURRENT = 2;
    /**
     * 未配置分块大小时的默认值（字符数）
     */
    private static final int DEFAULT_CHUNK_SIZE = 500;
    /**
     * 未配置分块重叠字符数时的默认值
     */
    private static final int DEFAULT_CHUNK_OVERLAP = 50;
    /**
     * 未配置文档图片数上限时的默认值
     */
    private static final int DEFAULT_MAX_IMAGES = 200;
    /**
     * 失败原因的最大留存长度
     */
    private static final int MAX_ERROR_LENGTH = 2000;

    @Inject
    protected AiUpstreamService upstreamService;
    @Inject
    protected IAiModelService aiModelService;
    @Inject
    protected IAiVectorIndexService aiVectorIndexService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected IConfigService configService;

    /**
     * 编码任务并发信号量（解析与向量化含CPU密集与外部调用，限制全局并发）
     */
    private volatile Semaphore encodeSemaphore;

    @Init
    public void init() {
        var maxConcurrent = configService.getInteger(ConfigKey.AI_ENCODE_MAX_CONCURRENT);
        encodeSemaphore = new Semaphore(maxConcurrent == null || maxConcurrent < 1 ? DEFAULT_ENCODE_CONCURRENT : maxConcurrent);
        //中断任务恢复与启动关键路径无依赖，后台执行（扫描失败仅告警）
        ThreadUtils.run(() -> recoverEncodingDocs());
    }

    @Override
    public void triggerEncode(Long docId, Long compId) {
        ThreadUtils.run(() -> {
            if (compId != null) {
                AuthSupport.setCompId(compId);
            }
            try {
                encode(docId);
            } catch (Throwable e) {
                log.error("AI文档编码任务执行失败，docId：{}", docId, e);
            } finally {
                AuthSupport.clear();
            }
        });
    }

    @Override
    public void encode(Long docId) {
        // CAS闸门：仅待编码/失败状态可进入，保证并发触发与多实例部署下同一文档只被编码一次
        var rows = db.updatable(SysAiKbDocEntity.class)
                .setColumns(doc -> doc.status().set(AiDocStatusEnum.ENCODING))
                .where(doc -> doc.id().eq(docId))
                .where(doc -> doc.status().in(List.of(AiDocStatusEnum.PENDING, AiDocStatusEnum.FAILED)))
                .executeRows();
        if (rows == 0) {
            log.info("跳过文档编码（状态已变更或文档不存在），docId：{}", docId);
            return;
        }
        try {
            encodeSemaphore.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            markFailed(docId, "编码任务等待被中断");
            return;
        }
        try {
            doEncode(docId);
        } catch (Throwable e) {
            log.error("AI文档编码失败，docId：{}", docId, e);
            markFailed(docId, e.getMessage());
        } finally {
            encodeSemaphore.release();
        }
    }

    @Override
    public void triggerKbReencode(Long kbId) {
        // 非编码中的文档重置为待编码（编码中的等待本轮完成后由用户再次触发）
        var rows = db.updatable(SysAiKbDocEntity.class)
                .setColumns(doc -> doc.status().set(AiDocStatusEnum.PENDING))
                .where(doc -> doc.kbId().eq(kbId))
                .where(doc -> doc.status().ne(AiDocStatusEnum.ENCODING))
                .executeRows();
        if (rows == 0) {
            return;
        }
        var docIds = db.queryable(SysAiKbDocEntity.class)
                .where(doc -> doc.kbId().eq(kbId))
                .where(doc -> doc.status().eq(AiDocStatusEnum.PENDING))
                .selectColumn(doc -> doc.id())
                .toList();
        var compId = AuthSupport.getCompId();
        for (var docId : docIds) {
            triggerEncode(docId, compId);
        }
        log.info("知识库[{}]配置变更，已重新排队[{}]个文档的编码任务", kbId, docIds.size());
    }

    @Override
    public void deleteByDocs(List<Long> docIds) {
        if (ListUtils.isEmpty(docIds)) {
            return;
        }
        var kbIds = db.queryable(SysAiKbDocEntity.class)
                .where(doc -> doc.id().in(docIds))
                .selectColumn(doc -> doc.kbId())
                .toList();
        doDeleteChunks(docIds);
        // 向量版本递增并释放内存索引，驱动后续检索基于最新数据
        for (var kbId : new LinkedHashSet<>(kbIds)) {
            bumpVectorRev(kbId);
        }
    }

    @Override
    public void deleteByKb(Long kbId) {
        var chunkIds = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.kbId().eq(kbId))
                .selectColumn(chunk -> chunk.id())
                .toList();
        for (var part : ListUtils.splitList(chunkIds, DELETE_BATCH_SIZE)) {
            db.deletable(SysAiKbChunkImageEntity.class)
                    .where(image -> image.chunkId().in(part))
                    .allowDeleteStatement(true)
                    .executeRows();
        }
        db.deletable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.kbId().eq(kbId))
                .allowDeleteStatement(true)
                .executeRows();
        // 向量版本递增并释放内存索引，驱动后续检索基于最新数据
        bumpVectorRev(kbId);
    }

    /**
     * 执行编码主体（读文件、解析、分块、向量化、写库）
     * 异常统一由调用方标记失败；写库为单事务，失败回滚后文档原有知识块保持原状
     *
     * @param docId 文档id
     */
    private void doEncode(Long docId) {
        var doc = queryById(docId);
        AssertUtils.notNull(doc, "文档不存在或已删除");
        var kb = db.queryable(SysAiKbEntity.class).whereById(doc.getKbId()).firstOrNull();
        AssertUtils.notNull(kb, "文档所属知识库不存在");
        var model = aiModelService.getById(kb.getEmbeddingModelId());
        AssertUtils.notNull(model, "知识库未配置有效的向量化模型");
        AssertUtils.isTrue(Boolean.TRUE.equals(model.getEnabled()), "知识库关联的向量化模型已停用");

        var data = fileService.readBytes(doc.getFileId());
        AssertUtils.notNull(data, "文档文件不存在或已被清理");
        ParsedDoc parsed;
        try {
            parsed = AiDocParser.parse(doc.getExt(), data, getMaxImages());
        } catch (IOException e) {
            throw new ArgumentException("文档解析失败：" + e.getMessage());
        }
        var chunkSize = kb.getChunkSize() == null ? DEFAULT_CHUNK_SIZE : kb.getChunkSize();
        var chunkOverlap = kb.getChunkOverlap() == null ? DEFAULT_CHUNK_OVERLAP : kb.getChunkOverlap();
        var chunks = AiTextSplitter.split(parsed, chunkSize, chunkOverlap);
        AssertUtils.isFalse(chunks.isEmpty(), "未能从文档中提取到有效文本内容");
        // 全部块先完成向量化（外部调用，在短事务之前完成）
        var vectors = embedChunks(model, kb, chunks);
        // 组装知识块与图片实体（图片文件保存也在事务外；如后续失败孤儿文件由文件服务回收机制处理）
        var context = buildEntities(doc, chunks, vectors);
        // 事务内替换旧块并落新块，向量版本递增驱动索引快照重建
        try (var transaction = DbUtils.beginTransaction()) {
            doDeleteChunks(List.of(doc.getId()));
            for (var part : ListUtils.splitList(context.chunkEntities(), INSERT_BATCH_SIZE)) {
                db.insertable(part).executeRows();
            }
            for (var part : ListUtils.splitList(context.imageEntities(), INSERT_BATCH_SIZE)) {
                db.insertable(part).executeRows();
            }
            db.updatable(SysAiKbEntity.class)
                    .setColumns(entity -> entity.vectorRev().increment())
                    .where(entity -> entity.id().eq(kb.getId()))
                    .executeRows();
            db.updatable(SysAiKbDocEntity.class)
                    .setColumns(entity -> {
                        entity.status().set(AiDocStatusEnum.READY);
                        entity.chunkCount().set(chunks.size());
                        entity.imageCount().set(context.imageEntities().size());
                        entity.errorMsg().set((String) null);
                    })
                    .where(entity -> entity.id().eq(docId))
                    .executeRows();
            transaction.commit();
        }
        log.info("AI文档编码完成，docId：{}，块数：{}，图片数：{}", docId, chunks.size(), context.imageEntities().size());
        // 提交后异步预热索引快照（写后预热）
        aiVectorIndexService.warmup(kb.getId());
    }

    /**
     * 分批向量化全部知识块（失败自动重试）
     *
     * @param model  向量化模型
     * @param kb     知识库
     * @param chunks 知识块列表
     * @return 与知识块一一对应的向量
     */
    private List<float[]> embedChunks(SysAiModelEntity model, SysAiKbEntity kb, List<SplitChunk> chunks) {
        var vectors = new ArrayList<float[]>(chunks.size());
        for (var batch : ListUtils.splitList(chunks, EMBED_BATCH_SIZE)) {
            var inputs = batch.stream().map(SplitChunk::getContent).toList();
            var response = embedBatch(model, inputs);
            var dataList = response == null ? null : response.getData();
            AssertUtils.isTrue(dataList != null && dataList.size() == inputs.size(), "向量化返回的数据条数与输入不一致");
            for (var item : dataList) {
                var embedding = item.getEmbedding();
                AssertUtils.notNull(embedding, "向量化返回了空向量");
                var vector = toFloatArray(embedding);
                if (kb.getDim() != null) {
                    AssertUtils.isTrue(vector.length == kb.getDim(), "向量维度[" + vector.length + "]与知识库配置的维度[" + kb.getDim() + "]不一致，请检查向量化模型配置");
                }
                vectors.add(vector);
            }
        }
        return vectors;
    }

    /**
     * 单批向量化请求（失败自动重试，退避间隔递增）
     *
     * @param model  向量化模型
     * @param inputs 输入文本列表
     * @return 向量化响应
     */
    private EmbeddingResponse embedBatch(SysAiModelEntity model, List<String> inputs) {
        var request = new EmbeddingRequest();
        request.setModel(model.getModelName());
        request.setInput(inputs);
        Throwable lastError = null;
        for (int i = 0; i <= EMBED_MAX_RETRY; i++) {
            try {
                return upstreamService.embedding(model, request);
            } catch (Throwable e) {
                lastError = e;
                if (i < EMBED_MAX_RETRY) {
                    log.warn("向量化请求失败将重试（第{}次），原因：{}", i + 1, e.getMessage());
                    try {
                        Thread.sleep(500L * (i + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw new ArgumentException("向量化请求失败：" + (lastError == null ? "未知原因" : lastError.getMessage()));
    }

    @Override
    public float[] embedText(SysAiModelEntity model, String text) {
        AssertUtils.notEmpty(text, "待向量化文本不能为空");
        var response = embedBatch(model, List.of(text));
        var dataList = response == null ? null : response.getData();
        AssertUtils.isTrue(dataList != null && !dataList.isEmpty(), "向量化返回的数据为空");
        var embedding = dataList.getFirst().getEmbedding();
        AssertUtils.notNull(embedding, "向量化返回了空向量");
        return toFloatArray(embedding);
    }

    /**
     * 组装知识块与块图片实体（图片文件保存至文件服务，跨文档按内容去重）
     *
     * @param doc     文档实体
     * @param chunks  知识块列表
     * @param vectors 知识块向量列表
     * @return 待落库的编码结果
     */
    private WriteContext buildEntities(SysAiKbDocEntity doc, List<SplitChunk> chunks, List<float[]> vectors) {
        var chunkEntities = new ArrayList<SysAiKbChunkEntity>(chunks.size());
        var imageEntities = new ArrayList<SysAiKbChunkImageEntity>();
        for (int i = 0; i < chunks.size(); i++) {
            var chunk = chunks.get(i);
            var chunkEntity = new SysAiKbChunkEntity();
            chunkEntity.setId(IdUtils.getId());
            chunkEntity.setKbId(doc.getKbId());
            chunkEntity.setDocId(doc.getId());
            chunkEntity.setSeq(i);
            chunkEntity.setContent(chunk.getContent());
            chunkEntity.setVector(VectorCodec.encode(vectors.get(i)));
            chunkEntity.setTokenCount(chunk.getContent().length() / 4);
            chunkEntities.add(chunkEntity);
            var seq = 0;
            for (var image : chunk.getImages()) {
                var imageEntity = new SysAiKbChunkImageEntity();
                imageEntity.setChunkId(chunkEntity.getId());
                imageEntity.setSeq(seq++);
                imageEntity.setSource(image.getSource());
                imageEntity.setName(truncate(image.getName(), 255));
                imageEntity.setExt(truncate(image.getExt(), 20));
                if (image.getSource() == AiImageSourceEnum.EMBED) {
                    imageEntity.setImageId(fileService.save(image.getData(), image.getName(), null));
                } else {
                    imageEntity.setUrl(truncate(image.getUrl(), 1000));
                }
                imageEntities.add(imageEntity);
            }
        }
        return new WriteContext(chunkEntities, imageEntities);
    }

    /**
     * 删除文档的知识块与块图片行（逻辑删除；事务与向量版本递增由调用方负责）
     *
     * @param docIds 文档id列表
     */
    private void doDeleteChunks(List<Long> docIds) {
        var chunkIds = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.docId().in(docIds))
                .selectColumn(chunk -> chunk.id())
                .toList();
        for (var part : ListUtils.splitList(chunkIds, DELETE_BATCH_SIZE)) {
            db.deletable(SysAiKbChunkImageEntity.class)
                    .where(image -> image.chunkId().in(part))
                    .allowDeleteStatement(true)
                    .executeRows();
        }
        db.deletable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.docId().in(docIds))
                .allowDeleteStatement(true)
                .executeRows();
    }

    /**
     * 知识库向量数据版本递增并释放内存索引
     *
     * @param kbId 知识库id
     */
    private void bumpVectorRev(Long kbId) {
        db.updatable(SysAiKbEntity.class)
                .setColumns(kb -> kb.vectorRev().increment())
                .where(kb -> kb.id().eq(kbId))
                .executeRows();
        aiVectorIndexService.invalidate(kbId);
    }

    /**
     * 标记文档编码失败（仅当仍处于编码中状态时生效）
     *
     * @param docId    文档id
     * @param errorMsg 失败原因
     */
    private void markFailed(Long docId, String errorMsg) {
        try {
            db.updatable(SysAiKbDocEntity.class)
                    .setColumns(doc -> {
                        doc.status().set(AiDocStatusEnum.FAILED);
                        doc.errorMsg().set(truncate(errorMsg, MAX_ERROR_LENGTH));
                    })
                    .where(doc -> doc.id().eq(docId))
                    .where(doc -> doc.status().eq(AiDocStatusEnum.ENCODING))
                    .executeRows();
        } catch (Throwable e) {
            log.error("标记文档编码失败状态时出错，docId：{}", docId, e);
        }
    }

    /**
     * 启动时恢复中断的编码任务（残留编码中状态的文档重置为待编码并重新排队）
     */
    private void recoverEncodingDocs() {
        List<SysAiKbDocEntity> docs;
        try {
            // 启动阶段无租户上下文，跨租户扫描；全新部署首次启动时表尚未创建，扫描失败直接跳过（此时不可能存在中断任务）
            docs = db.queryable(SysAiKbDocEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysAiKbDocEntity.class))))
                    .where(doc -> doc.status().eq(AiDocStatusEnum.ENCODING))
                    .toList();
        } catch (Throwable e) {
            log.warn("AI文档编码任务恢复扫描跳过：{}", truncate(e.getMessage(), 500));
            return;
        }
        if (docs.isEmpty()) {
            return;
        }
        log.info("AI文档编码任务恢复：发现[{}]个中断编码的文档，将重新排队", docs.size());
        for (var doc : docs) {
            var rows = db.updatable(SysAiKbDocEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysAiKbDocEntity.class))))
                    .setColumns(entity -> entity.status().set(AiDocStatusEnum.PENDING))
                    .where(entity -> entity.id().eq(doc.getId()))
                    .where(entity -> entity.status().eq(AiDocStatusEnum.ENCODING))
                    .executeRows();
            if (rows > 0) {
                triggerEncode(doc.getId(), doc.getCompId());
            }
        }
    }

    /**
     * 读取文档图片数量上限配置
     *
     * @return 图片数量上限
     */
    private int getMaxImages() {
        var maxImages = configService.getInteger(ConfigKey.AI_DOC_MAX_IMAGES);
        return maxImages == null || maxImages < 1 ? DEFAULT_MAX_IMAGES : maxImages;
    }

    /**
     * List&lt;Float&gt;转float数组（空元素按0处理）
     *
     * @param list 浮点列表
     * @return float数组
     */
    private float[] toFloatArray(List<Float> list) {
        var array = new float[list.size()];
        for (int i = 0; i < array.length; i++) {
            var value = list.get(i);
            array[i] = value == null ? 0f : value;
        }
        return array;
    }

    /**
     * 截断过长的文本
     *
     * @param str       原文本
     * @param maxLength 最大长度
     * @return 截断后的文本
     */
    private String truncate(String str, int maxLength) {
        if (str == null || str.length() <= maxLength) {
            return str;
        }
        return str.substring(0, maxLength);
    }

    /**
     * 待落库的编码结果
     *
     * @param chunkEntities 知识块实体列表
     * @param imageEntities 知识块图片实体列表
     */
    private record WriteContext(List<SysAiKbChunkEntity> chunkEntities, List<SysAiKbChunkImageEntity> imageEntities) {
    }
}
