package com.openloom.core.service.impl.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.AiDocStatusEnum;
import com.openloom.core.domain.ai.AiImageSourceEnum;
import com.openloom.core.domain.ai.AiKbDocQuery;
import com.openloom.core.domain.ai.SysAiChatReferenceImage;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbChunkImageEntity;
import com.openloom.core.domain.ai.SysAiKbDocDTO;
import com.openloom.core.domain.ai.SysAiKbDocEntity;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.proxy.SysAiKbDocEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiDocProcessService;
import com.openloom.core.service.ai.IAiKbDocService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.domain.ai.ParsedDoc;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * AI知识库文档服务
 */
@XSlf4j
@Component
@Valid
public class AiKbDocService extends BaseService<SysAiKbDocEntity, SysAiKbDocEntityProxy> implements IAiKbDocService, TableSyncProvider {
    /**
     * 未配置文档大小上限时的默认值（MB）
     */
    private static final long DEFAULT_MAX_SIZE_MB = 20;
    /**
     * 图片缓存秒数（文件内容不可变，fileId即内容标识）
     */
    private static final long IMAGE_CACHE_SECONDS = 604800;

    @Inject
    protected IAiDocProcessService aiDocProcessService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected IConfigService configService;

    private final String businessName = "AI知识库文档";
    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysAiKbDocEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    @Transaction
    public void upload(Long kbId, UploadedFile[] files) throws IOException {
        AssertUtils.isTrue(files != null && files.length > 0, "请选择要上传的文件");
        var kb = db.queryable(SysAiKbEntity.class).whereById(kbId).firstOrNull();
        AssertUtils.notNull(kb, "知识库不存在");
        var maxSizeMb = getMaxSizeMb();
        var maxSizeBytes = maxSizeMb * 1024 * 1024;
        var compId = AuthSupport.getCompId();
        var docIds = new ArrayList<Long>();
        for (var file : files) {
            var fileName = file.getName();
            var ext = extractExt(fileName);
            AssertUtils.isTrue(AiDocParser.SUPPORTED_EXTS.contains(ext), "文件[" + fileName + "]格式不支持，仅支持：" + String.join("/", AiDocParser.SUPPORTED_EXTS));
            var data = file.getContentAsBytes();
            AssertUtils.isTrue(data != null && data.length > 0, "文件[" + fileName + "]内容为空");
            AssertUtils.isTrue(data.length <= maxSizeBytes, "文件[" + fileName + "]超过大小上限[" + maxSizeMb + "MB]");
            var doc = new SysAiKbDocEntity();
            doc.setKbId(kbId);
            doc.setFileId(fileService.save(data, fileName, null));
            doc.setFileName(fileName);
            doc.setExt(ext);
            doc.setSize((long) data.length);
            doc.setStatus(AiDocStatusEnum.PENDING);
            doc.setChunkCount(0);
            doc.setImageCount(0);
            insert(doc);
            docIds.add(doc.getId());
        }
        // 事务提交后再触发编码（异步线程需读到已提交的文档记录）
        afterTranCommit(() -> docIds.forEach(docId -> aiDocProcessService.triggerEncode(docId, compId)));
    }

    @Override
    public @NonNull EasyPageResult<SysAiKbDocDTO> getPageList(AiKbDocQuery query) {
        return query(doc -> {
            doc.kbId().eq(query.getKbId());
            doc.fileName().like(query.getFileName());
            doc.status().eq(query.getStatus());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysAiKbDocDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    public void reencode(Long docId) {
        var doc = queryById(docId);
        AssertUtils.notNull(doc, "文档不存在");
        // CAS重置为待编码（编码中的文档不允许重置，等待本轮编码完成）
        var rows = updatable()
                .setColumns(entity -> entity.status().set(AiDocStatusEnum.PENDING))
                .where(entity -> entity.id().eq(docId))
                .where(entity -> entity.status().ne(AiDocStatusEnum.ENCODING))
                .executeRows();
        AssertUtils.isTrue(rows > 0, "文档正在编码中，请等待编码完成后重试");
        aiDocProcessService.triggerEncode(docId, AuthSupport.getCompId());
    }

    @Override
    @Lock(value = LockKey.AI_KB_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> docIds) {
        if (ListUtils.isEmpty(docIds)) {
            return;
        }
        AssertUtils.isTrue(query(doc -> doc.id().in(docIds)).any(), "文档不存在或已删除");
        // 先删编码数据（含向量版本递增），再逻辑删除文档记录
        aiDocProcessService.deleteByDocs(docIds);
        deleteByIds(docIds);
    }

    @Override
    @Transaction
    public void deleteByKb(Long kbId) {
        // 先删编码数据（知识块与图片），再逻辑删除知识库下的全部文档
        aiDocProcessService.deleteByKb(kbId);
        db.deletable(SysAiKbDocEntity.class)
                .where(doc -> doc.kbId().eq(kbId))
                .allowDeleteStatement(true)
                .executeRows();
    }

    @Override
    public @NonNull List<SysAiChatReferenceImage> listImages(Long docId) {
        var doc = db.queryable(SysAiKbDocEntity.class).whereById(docId).firstOrNull();
        AssertUtils.notNull(doc, "文档不存在");
        // 图片表不含文档id，经知识块关联：先按块序号取该文档的块id，再按块id分批取图片（块数可能较多，规避IN列表长度限制）
        var chunkIds = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.docId().eq(docId))
                .orderBy(chunk -> chunk.seq().asc())
                .selectColumn(chunk -> chunk.id())
                .toList();
        if (chunkIds.isEmpty()) {
            return List.of();
        }
        var chunkOrder = new HashMap<Long, Integer>(chunkIds.size());
        for (var i = 0; i < chunkIds.size(); i++) {
            chunkOrder.put(chunkIds.get(i), i);
        }
        var images = new ArrayList<SysAiKbChunkImageEntity>();
        for (var part : ListUtils.splitList(chunkIds, 500)) {
            images.addAll(db.queryable(SysAiKbChunkImageEntity.class)
                    .where(image -> image.chunkId().in(part))
                    .toList());
        }
        images.sort(Comparator.comparingInt((SysAiKbChunkImageEntity image) -> chunkOrder.getOrDefault(image.getChunkId(), 0))
                .thenComparingInt(image -> image.getSeq() == null ? 0 : image.getSeq()));
        var result = new ArrayList<SysAiChatReferenceImage>(images.size());
        for (var image : images) {
            result.add(toReferenceImage(image));
        }
        return result;
    }

    @Override
    public void writeImage(Long imageId) {
        // imageId参数是图片文件id（非记录主键id），须按imageId列查询
        var image = db.queryable(SysAiKbChunkImageEntity.class)
                .where(entity -> entity.imageId().eq(imageId))
                .firstOrNull();
        AssertUtils.notNull(image, "图片不存在或已删除");
        AssertUtils.isTrue(image.getSource() == AiImageSourceEnum.EMBED, "外链图片请直接访问原始地址");
        // 文件内容不可变（fileId即内容标识），允许浏览器长效缓存
        Context.current().headerAdd("Cache-Control", "private, max-age=" + IMAGE_CACHE_SECONDS);
        fileService.readToResponse(image.getImageId(), Context.current(), false);
    }

    /**
     * 知识块图片实体转引用配图
     *
     * @param entity 图片实体
     * @return 引用配图
     */
    private SysAiChatReferenceImage toReferenceImage(SysAiKbChunkImageEntity entity) {
        var image = new SysAiChatReferenceImage();
        image.setImageId(entity.getImageId());
        image.setName(entity.getName());
        image.setExt(entity.getExt());
        image.setSource(entity.getSource());
        image.setUrl(entity.getUrl());
        return image;
    }

    /**
     * 提取文件扩展名（小写，不含点）
     *
     * @param fileName 文件名
     * @return 扩展名（无扩展名时为空串）
     */
    private String extractExt(String fileName) {
        if (StringUtils.isEmpty(fileName)) {
            return "";
        }
        var index = fileName.lastIndexOf('.');
        return index < 0 || index == fileName.length() - 1 ? "" : fileName.substring(index + 1).toLowerCase();
    }

    /**
     * 读取文档大小上限配置
     *
     * @return 大小上限（MB）
     */
    private long getMaxSizeMb() {
        var maxSizeMb = configService.getInteger(ConfigKey.AI_DOC_MAX_SIZE_MB);
        return maxSizeMb == null || maxSizeMb < 1 ? DEFAULT_MAX_SIZE_MB : maxSizeMb;
    }
}
