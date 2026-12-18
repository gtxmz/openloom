package com.openloom.core.service.impl.file;

import cn.hutool.core.io.FileUtil;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.FileContentType;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.constant.FileSource;
import com.openloom.core.domain.file.FileDTO;
import com.openloom.core.domain.file.FileName;
import com.openloom.core.domain.file.FileQuery;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.file.SysFilePathEntity;
import com.openloom.core.domain.file.proxy.SysFileEntityProxy;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ReadOnlyFile;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.file.storage.IStorageBackend;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.file.storage.StorageKeys;
import com.openloom.core.service.impl.file.storage.StorageRootResolver;
import com.openloom.core.service.impl.lock.LocalLockSupport;
import com.openloom.core.utils.ClusterUtils;
import lombok.Data;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 文件服务公共实现：数据库台账、去重、过期与孤儿清理、SVG 消毒与预览安全策略。
 * <p>物理存储统一委托 {@link IStorageBackend}；历史记录（storage_type 为空或 local-abs）按绝对路径只读兼容。</p>
 */
@XSlf4j
public abstract class AbstractFileService extends BaseService<SysFileEntity, SysFileEntityProxy>
        implements IFileService, TableSyncProvider {
    /**
     * 过期文件清理单批条数
     */
    private static final int EXPIRED_DELETE_BATCH_SIZE = 200;

    /**
     * 过期文件清理单次上限：防止异常数据导致任务长时间占用
     */
    private static final int EXPIRED_DELETE_MAX_PER_RUN = 5000;

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysFileEntity.class, SysFilePathEntity.class, SysFileContextEntity.class};

    @Inject
    protected IFileService self;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected StorageRootResolver storageRootResolver;

    /**
     * 当前存储后端
     */
    protected abstract IStorageBackend currentBackend();

    /**
     * 按类型取存储后端
     */
    protected abstract IStorageBackend backendOf(String storageType);

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Transaction
    public Long save(byte[] data, @NotBlank(message = "文件名不能为空") String fileName, @Nullable String hash) {
        var isSvg = isSvgFileName(fileName);
        var dataToSave = isSvg ? sanitizeSvg(data) : data;
        var md5 = StringUtils.isEmpty(hash) ? HashUtils.md5(dataToSave) : hash;
        AssertUtils.isTrue(md5.length() == 32, "hash不正确");
        var size = dataToSave.length;
        var key = getNewStorageKey();
        final boolean[] saveFile = {false};
        var id = save(saveFile, size, key, md5, fileName, isSvg, null, null);
        if (saveFile[0]) {
            storeBytes(key, dataToSave);
        }
        return id;
    }

    @Override
    @Transaction
    public Long save(@NotNull(message = "文件不能为空") File file, String fileName, @Nullable String hash) {
        return save(file, fileName, hash, null);
    }

    @Override
    @Transaction
    public Long save(@NotNull(message = "文件不能为空") File file, String fileName, @Nullable String hash,
                     @Nullable LocalDateTime expireTime) {
        return save(file, fileName, hash, null, expireTime);
    }

    @Override
    @Transaction
    public Long save(@NotNull(message = "文件不能为空") File file, String fileName, @Nullable String hash,
                     @Nullable String source, @Nullable LocalDateTime expireTime) {
        AssertUtils.isFalse(StringUtils.isEmpty(file.getName()) && StringUtils.isEmpty(fileName), "fileName与file.getName()不能均为空");
        fileName = StringUtils.isEmpty(fileName) ? file.getName() : fileName;
        var isSvg = isSvgFileName(fileName);
        var key = getNewStorageKey();
        final boolean[] saveFile = {false};
        if (isSvg) {
            // SVG 需按整体内容消毒，内容可能变化；hash/size 以消毒后内容为准
            var dataToSave = sanitizeSvg(FileUtil.readBytes(file));
            var md5 = StringUtils.isEmpty(hash) ? HashUtils.md5(dataToSave) : hash;
            AssertUtils.isTrue(md5.length() == 32, "hash不正确");
            var id = save(saveFile, dataToSave.length, key, md5, fileName, true, source, expireTime);
            if (saveFile[0]) {
                storeBytes(key, dataToSave);
            }
            return id;
        }
        // 非 SVG 走流式：摘要与写入都分块处理，大文件不整体载入内存
        var size = file.length();
        var md5 = StringUtils.isEmpty(hash) ? HashUtils.md5(file) : hash;
        AssertUtils.isTrue(md5.length() == 32, "hash不正确");
        var id = save(saveFile, size, key, md5, fileName, false, source, expireTime);
        if (saveFile[0]) {
            storeFile(key, file);
        }
        return id;
    }

    @Override
    public Long save(@NotNull(message = "输入流不能为空") InputStream is,
                     @NotBlank(message = "文件名不能为空") String fileName,
                     @NotBlank(message = "文件哈希不能为空") String hash,
                     long size) {
        AssertUtils.isTrue(hash.length() == 32, "hash不正确");
        var key = getNewStorageKey();
        final boolean[] saveFile = {false};
        if (isSvgFileName(fileName)) {
            // SVG 经消毒后内容可能变化，hash/size 以消毒后内容为准重新计算
            byte[] dataToSave;
            try {
                dataToSave = sanitizeSvg(is.readAllBytes());
            } catch (IOException e) {
                throw new BusinessException("IO异常", e.getMessage());
            }
            var finalHash = HashUtils.md5(dataToSave);
            var id = save(saveFile, dataToSave.length, key, finalHash, fileName, true, null, null);
            if (saveFile[0]) {
                storeBytes(key, dataToSave);
            }
            return id;
        }
        var id = save(saveFile, size, key, hash, fileName, false, null, null);
        if (saveFile[0]) {
            storeStream(key, is, size);
        }
        return id;
    }

    @Override
    @Transaction
    public Long save(byte[] data, @NotBlank(message = "文件名不能为空") String fileName, @Nullable String hash,
                     @Nullable String source, @Nullable LocalDateTime expireTime) {
        var isSvg = isSvgFileName(fileName);
        var dataToSave = isSvg ? sanitizeSvg(data) : data;
        var md5 = StringUtils.isEmpty(hash) ? HashUtils.md5(dataToSave) : hash;
        AssertUtils.isTrue(md5.length() == 32, "hash不正确");
        var key = getNewStorageKey();
        final boolean[] saveFile = {false};
        var id = save(saveFile, dataToSave.length, key, md5, fileName, isSvg, source, expireTime);
        if (saveFile[0]) {
            storeBytes(key, dataToSave);
        }
        return id;
    }

    @Override
    public ReadOnlyFile readFile(@NotNull(message = "文件ID不能为空") Long fileId) {
        var file = new ReadOnlyFile(resolveLocalPath(fileId).toString());
        if (!file.exists()) {
            throw new BusinessException("错误", "文件路径不存在，可能已被删除");
        }
        return file;
    }

    @Override
    public byte[] readBytes(Long fileId) {
        return FileUtil.readBytes(resolveLocalPath(fileId));
    }

    @Override
    public void readToResponse(@NotNull(message = "文件ID不能为空") Long fileId,
                               @NotNull(message = "http上下文不能为空") Context context,
                               Boolean attachment) {
        var file = self.readFile(fileId);
        var fileName = self.getName(fileId);

        // 1. 推断 MIME 类型，并决定是否需要强制按附件下载
        String inferredContentType = FileContentType.getContentTypeByFileName(fileName);
        boolean forceAttachment = attachment == null || attachment || !isSafeForInline(inferredContentType);
        String contentType = forceAttachment ? FileContentType.BIN.contentType() : inferredContentType;

        context.contentType(contentType);
        context.charset("utf-8");

        // 2. 文件名消毒：移除控制字符，防止 Content-Disposition 被浏览器解码后产生 CRLF 等注入
        // URLEncoder 与 encodeRfc5987 已会把 % 编码为 %25，因此字面量 %0D%0A 不会解码为控制字符
        var sanitizedFileName = sanitizeFileNameForHeader(fileName);
        var rfcFileName = encodeRfc5987(sanitizedFileName);
        var asciiName = URLEncoder.encode(sanitizedFileName, StandardCharsets.ISO_8859_1);

        if (forceAttachment) {
            context.headerAdd("Content-disposition", "attachment;filename=\"" + asciiName
                    + "\"; filename*=utf-8''" + rfcFileName);
        } else if (FileContentType.SVG.contentType().equals(contentType)) {
            // SVG 即使经白名单消毒，也按文档渲染，仍可能触发布局/外部请求：
            // 加 sandbox CSP（禁用脚本与表单、把文档降为不透明源）+ nosniff，双保险
            context.headerSet("Content-Security-Policy", "sandbox; default-src 'none'; img-src data: https:; style-src 'unsafe-inline'");
            context.headerSet("X-Content-Type-Options", "nosniff");
        }

        try {
            // 3. SVG inline 预览时做兜底消毒：打标版本为当前消毒器版本则直接流式返回，
            //    未打标或版本落后（旧消毒器遗留）则读取字节后重新消毒再写出，并回写打标与版本号
            if (!forceAttachment && FileContentType.SVG.contentType().equals(contentType)) {
                var row = query(f -> f.id().eq(fileId))
                        .select(f -> Select.of(SvgSanitizeFlag.class, f.FETCHER.svgSanitized(), f.FETCHER.svgSanitizedVersion()))
                        .firstOrNull();
                if (row != null && Boolean.TRUE.equals(row.getSvgSanitized())
                        && row.getSvgSanitizedVersion() != null
                        && row.getSvgSanitizedVersion() >= FileContentType.SVG_SANITIZER_VERSION) {
                    FileUtil.writeToStream(file, context.outputStream());
                } else {
                    var bytes = FileUtil.readBytes(file);
                    context.outputStream().write(sanitizeSvg(bytes));
                    //重新消毒后回写打标与版本号：下次预览直接流式返回，避免重复消毒
                    markSvgSanitized(fileId);
                }
            } else {
                FileUtil.writeToStream(file, context.outputStream());
            }
            context.setHandled(true);
        } catch (IOException e) {
            throw new BusinessException("IO异常", e.getMessage());
        }
    }

    /**
     * SVG 消毒打标快照：判定现有打标是否由当前版本消毒器产生
     */
    @Data
    public static class SvgSanitizeFlag {
        /**
         * 是否已完成消毒
         */
        private Boolean svgSanitized;
        /**
         * 消毒器版本号（历史数据为 null）
         */
        private Integer svgSanitizedVersion;
    }

    /**
     * 回写 SVG 消毒打标与消毒器版本号（读取时补消毒后调用）。
     * <p>失败只记日志：本次响应内容已经消毒，打标失败只会导致下次再消毒一次。</p>
     *
     * @param fileId 文件ID
     */
    private void markSvgSanitized(Long fileId) {
        try {
            updatable()
                    .setColumns(f -> {
                        f.svgSanitized().set(true);
                        f.svgSanitizedVersion().set(FileContentType.SVG_SANITIZER_VERSION);
                    })
                    .whereById(fileId)
                    .executeRows();
            cacheService.remove(CacheKey.FILE + ":" + fileId);
        } catch (Exception e) {
            log.warn("SVG 消毒打标回写失败（不影响本次响应）: fileId={}", fileId, e);
        }
    }

    @Override
    @Cache(key = CacheKey.FILE + ":${fileId}")
    public String getName(@NotNull(message = "文件ID不能为空") Long fileId) {
        return query(file -> file.id().eq(fileId))
                .select(file -> file.fileName())
                .firstOrNull();
    }

    @Override
    public Long getCompIdById(@NotNull(message = "文件ID不能为空") Long fileId) {
        //免登录场景下无租户上下文，须忽略租户过滤才能按主键读到文件所属租户
        return query(file -> file.id().eq(fileId))
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                .select(file -> file.compId())
                .firstOrNull();
    }

    @Override
    public List<FileName> getNameList(List<Long> fileIds) {
        log.info("fileIds:{}", fileIds);
        AssertUtils.notEmpty(fileIds, "id列表不能为空");
        return query()
                .leftJoin(SysFilePathEntity.class, (file, filePath) -> file.filePathId().eq(filePath.id()))
                .where((file, _) -> file.id().in(fileIds))
                .select((file, filePath) -> Select.of(FileName.class, file.FETCHER.id().fileName(),
                        filePath.size().as(FileName.Fields.size), file.createTime().as(FileName.Fields.createTime)))
                .toList();
    }

    @Override
    @Transaction
    @Lock(LockKey.FILE_EDIT)
    public void delete(@NotNull(message = "文件ID不能为空") Long fileId) {
        //先根据fileId查找pathId
        var filePathId = query(file -> file.id().eq(fileId)).select(file -> file.filePathId()).firstOrNull();
        AssertUtils.notNull(filePathId, "文件ID[" + fileId + "]不存在");
        deleteById(fileId);
        cacheService.remove(CacheKey.FILE + ":" + fileId);
        if (query().configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                .where(file -> file.filePathId().eq(filePathId)).count() == 0) { //此处需要忽略公司/租户的筛选，否则无法知道对应的pathId是否真的还有在使用
            //该fileId对应path没有其他引用，删除fileId则同步删除pathId，对应文件不删除，由定时任务根据过期时间来自动删除
            db.deletable(SysFilePathEntity.class)
                    .whereById(filePathId)
                    .executeRows();
        }
    }

    @Override
    public void deleteOrphanedFiles(int days) {
        var filePathList = db.queryable(SysFilePathEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysFilePathEntity.class))))
                .where(filePath -> {
                    filePath.deleted().eq(true);
                    filePath.fileDeleted().eq(false);
                    filePath.updateTime().le(LocalDateTime.now().plusDays(days * -1));
                })
                .toList();
        if (filePathList.isEmpty()) {
            return;
        }
        //同步逐条删除物理文件，仅对删除成功的记录更新fileDeleted标记；删除失败的保留标记以便下次重试
        var deletedIds = new ArrayList<Long>();
        for (var filePath : filePathList) {
            try {
                deletePhysical(filePath.getPath(), filePath.getStorageType());
                deletedIds.add(filePath.getId());
            } catch (Exception e) {
                log.warn("删除孤儿文件失败,path:{},原因:{}", filePath.getPath(), e.getMessage(), e);
            }
        }
        if (deletedIds.isEmpty()) {
            return;
        }
        db.updatable(SysFilePathEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysFilePathEntity.class))))
                .setColumns(filePath -> filePath.fileDeleted().set(true))
                .whereByIds(deletedIds)
                .executeRows();
    }

    @Override
    @Transaction
    public FileDeleteResult deleteFilesBySource(@NotBlank(message = "文件来源不能为空") String source,
                                                @Nullable LocalDateTime expireBefore) {
        var files = db.queryable(SysFileEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                .where(file -> {
                    file.source().eq(source);
                    if (expireBefore != null) {
                        file.expireTime().le(expireBefore);
                    }
                })
                .toList();
        int count = 0;
        long bytes = 0L;
        for (var file : files) {
            bytes += pathSize(file.getFilePathId());
            deleteExpired(file);
            count++;
        }
        return new FileDeleteResult(count, bytes);
    }

    @Override
    @Transaction
    public int deleteDeletedFilesBySource(@NotBlank(message = "文件来源不能为空") String source, int days) {
        AssertUtils.isTrue(days >= 0, "保留天数不能为负数");
        var cutoff = LocalDateTime.now().minusDays(days);
        return (int) db.deletable(SysFileEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(
                        EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class),
                        EasyQueryConfigType.IGNORE_DELETED, List.of(SysFileEntity.class))))
                .where(file -> {
                    file.source().eq(source);
                    file.deleted().eq(true);
                    file.updateTime().le(cutoff);
                })
                .executeRows();
    }

    /**
     * 查询物理路径记录的大小
     *
     * @param filePathId 文件路径ID
     * @return 字节数，路径不存在时返回 0
     */
    protected long pathSize(Long filePathId) {
        if (filePathId == null) {
            return 0L;
        }
        var size = db.queryable(SysFilePathEntity.class)
                .whereById(filePathId)
                .select(filePath -> filePath.size())
                .firstOrNull();
        return size == null ? 0L : size;
    }

    /**
     * 逻辑删除已到期的文件（保存时设置了 expireTime 的文件）
     * <p>跨租户扫描且无登录态：查询忽略租户过滤；物理文件不在此处删除，
     * sys_file_path 无其他引用时转为逻辑删除，再由 {@link #deleteOrphanedFiles(int)} 按保留期清理存储。</p>
     *
     * @return 本次逻辑删除的文件数量
     */
    @Override
    public int deleteExpiredFiles() {
        var now = LocalDateTime.now();
        var deleted = 0;
        while (deleted < EXPIRED_DELETE_MAX_PER_RUN) {
            var expired = db.queryable(SysFileEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                    .where(file -> file.expireTime().le(now))
                    .limit(0, EXPIRED_DELETE_BATCH_SIZE)
                    .toList();
            if (expired.isEmpty()) {
                break;
            }
            for (var file : expired) {
                deleteExpired(file);
            }
            deleted += expired.size();
        }
        if (deleted > 0) {
            log.info("==> 已清理过期文件:{}个", deleted);
        }
        return deleted;
    }

    /**
     * 删除单个过期文件：逻辑删除文件记录，并回收已无任何引用的物理路径记录
     *
     * @param file 过期文件记录
     */
    private void deleteExpired(SysFileEntity file) {
        db.deletable(SysFileEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysFileEntity.class))))
                .whereById(file.getId())
                .executeRows();
        cacheService.remove(CacheKey.FILE + ":" + file.getId());
        var filePathId = file.getFilePathId();
        if (filePathId == null) {
            return;
        }
        var using = db.queryable(SysFileEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                .where(item -> item.filePathId().eq(filePathId))
                .count();
        if (using > 0) {
            return;
        }
        db.deletable(SysFilePathEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysFilePathEntity.class))))
                .whereById(filePathId)
                .executeRows();
    }

    @Override
    public Long getFilePathId(@NotBlank(message = "文件哈希值不能为空") String hash, long fileSize) {
        return db.queryable(SysFilePathEntity.class)
                .where(filePath -> {
                    filePath.hash().eq(hash);
                    filePath.size().eq(fileSize);
                })
                .select(filePath -> filePath.id())
                .firstOrNull();
    }

    @Override
    public EasyPageResult<FileDTO> getFilePageList(@NotNull(message = "查询条件不能为空") @Validated FileQuery query) {
        boolean isSuperAdmin = AuthSupport.getUserInfo() != null && AuthSupport.getUserInfo().isSuperAdmin();
        return query()
                .leftJoin(SysFilePathEntity.class, (file, filePath) -> file.filePathId().eq(filePath.id()))
                .leftJoin(SysUserEntity.class, (file, filePath, user) -> file.createBy().eq(user.id()))
                .leftJoin(SysAdminEntity.class, (file, filePath, user, admin) -> file.createBy().eq(admin.id()))
                .configure(config -> {
                    if (isSuperAdmin) {
                        // 超级管理员忽略公司/租户ID
                        config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class)));
                    }
                })
                .whereObject(query)
                .where((file, filePath, user, admin) -> {
                    //文件管理只展示业务文件，日志正文等系统内部文件由所属模块自行管理
                    file.or(() -> {
                        file.source().isNull();
                        file.source().eq(FileSource.BIZ);
                    });
                    if (StringUtils.isNotEmpty(query.getUser())) {
                        file.or(() -> {
                            user.account().like(query.getUser());
                            user.name().like(query.getUser());
                            admin.account().like(query.getUser());
                            admin.name().like(query.getUser());
                        });
                    }
                })
                .orderBy((file, filePath, user, admin) -> {
                    var sortParam = query.getSortParam();
                    if (sortParam == null || StringUtils.isEmpty(sortParam.getProp())) {
                        file.createTime().desc();
                    } else {
                        var prop = sortParam.getProp();
                        if (FileDTO.Fields.size.equals(prop)) {
                            if (sortParam.isAsc()) {
                                filePath.size().asc();
                            } else {
                                filePath.size().desc();
                            }
                        } else if (FileDTO.Fields.time.equals(prop)) {
                            if (sortParam.isAsc()) {
                                file.createTime().asc();
                            } else {
                                file.createTime().desc();
                            }
                        }
                    }
                })
                .select((file, filePath, user, admin) ->
                        Select.of(FileDTO.class, file.FETCHER.id().fileName(), file.createTime().as(FileDTO.Fields.time), filePath.FETCHER.path().size().hash(),
                                user.expression().caseWhen(() -> user.account().isNotNull())
                                        .then(user.expression().stringFormat("{0}({1})", user.account(), user.name()))
                                        .elseEnd(admin.expression().stringFormat("{0}({1})", admin.account(), admin.name()))
                                        .as(FileDTO.Fields.user))
                ).toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
    }

    protected Long save(final boolean[] saveFile,
                        final long size,
                        final String key,
                        final String hash,
                        final String fileName,
                        final boolean svgSanitized,
                        final String source,
                        final LocalDateTime expireTime) {
        final Long[] filePathId = new Long[1];
        final Long[] id = new Long[1];
        Long compId = AuthSupport.getCompId();
        AssertUtils.notNull(compId, "公司/租户ID不能为空");
        LocalLockSupport.tryLock(LockKey.FILE_EDIT, () -> {
            //锁内复查，避免锁外预查产生TOCTOU导致并发上传相同文件时产生重复记录与重复物理文件
            filePathId[0] = getFilePathId(hash, size);
            if (filePathId[0] == null) {
                saveFile[0] = true;
                var filePathEntity = new SysFilePathEntity();
                filePathEntity.setId(IdUtils.getId());
                filePathEntity.setPath(key);
                filePathEntity.setStorageType(currentBackend().type());
                filePathEntity.setSize(size);
                filePathEntity.setHash(hash);
                db.insertable(filePathEntity).executeRows();
                filePathId[0] = filePathEntity.getId();
            }
            Long finalFilePathId = filePathId[0];
            // 每次上传独立生成 fileId：fileId 是业务引用的身份，跨流程/页面共用同一 fileId 会导致一处删除后另一处附件失效；
            // 物理文件仍由 sys_file_path 按 hash+size 复用，不额外占用存储
            var fileEntity = new SysFileEntity();
            fileEntity.setId(IdUtils.getId());
            fileEntity.setFileName(fileName);
            fileEntity.setFilePathId(finalFilePathId);
            fileEntity.setCompId(compId);
            fileEntity.setSource(StringUtils.isEmpty(source) ? FileSource.BIZ : source);
            fileEntity.setExpireTime(expireTime);
            if (svgSanitized) {
                fileEntity.setSvgSanitized(true);
                //打标必须带消毒器版本号：旧版本打标的文件在 inline 预览时会被重新消毒
                fileEntity.setSvgSanitizedVersion(FileContentType.SVG_SANITIZER_VERSION);
            }
            insert(fileEntity);
            id[0] = fileEntity.getId();
        });
        return id[0];
    }

    /**
     * 解析文件对应的本地可读路径：当前后端按 key 取（s3 会落本地缓存），历史行直接使用绝对路径
     *
     * @param fileId 文件ID
     * @return 本地路径
     */
    protected Path resolveLocalPath(Long fileId) {
        var row = query()
                .leftJoin(SysFilePathEntity.class, (file, filePath) -> file.filePathId().eq(filePath.id()))
                .where((file, _) -> file.id().eq(fileId))
                .select((_, filePath) -> Select.of(PathRow.class, filePath.FETCHER.path().as(PathRow.Fields.path),
                        filePath.FETCHER.storageType().as(PathRow.Fields.storageType)))
                .firstOrNull();
        AssertUtils.notNull(row, "文件ID[" + fileId + "]或其对应文件路径不存在");
        try {
            return localOf(row.getPath(), row.getStorageType());
        } catch (BusinessException e) {
            throw new BusinessException("文件路径不存在，可能已被删除", e);
        }
    }

    /**
     * 路径快照
     */
    @Data
    public static class PathRow {
        private String path;
        private String storageType;

        public static final class Fields {
            public static final String path = "path";
            public static final String storageType = "storageType";

            private Fields() {
            }
        }
    }

    /**
     * 集群模式启动校验：存在 local-abs 历史记录时，其绝对路径只有落在共享根目录下才可跨节点读取。
     * 根目录未显式配置或未覆盖历史绝对路径时打明显告警，提示改为共享卷/S3 或开启存量迁移；不影响启动。
     */
    protected void checkClusterStorageOnStartup() {
        if (!ClusterUtils.isClusterMode() || db == null) {
            return;
        }
        try {
            var legacyCount = db.queryable(SysFilePathEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(
                            EasyQueryConfigType.IGNORE_COMP, List.of(SysFilePathEntity.class),
                            EasyQueryConfigType.IGNORE_DELETED, List.of(SysFilePathEntity.class))))
                    .where(f -> f.or(() -> {
                        f.storageType().isNull();
                        f.storageType().eq("");
                        f.storageType().eq(IStorageBackend.TYPE_LOCAL_ABS);
                    }))
                    .count();
            if (legacyCount <= 0) {
                return;
            }
            var storageType = storageRootResolver.storageType();
            var root = storageRootResolver.sharedRoot();
            var samplePaths = db.queryable(SysFilePathEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(
                            EasyQueryConfigType.IGNORE_COMP, List.of(SysFilePathEntity.class),
                            EasyQueryConfigType.IGNORE_DELETED, List.of(SysFilePathEntity.class))))
                    .where(f -> f.or(() -> {
                        f.storageType().isNull();
                        f.storageType().eq("");
                        f.storageType().eq(IStorageBackend.TYPE_LOCAL_ABS);
                    }))
                    .select(f -> f.path())
                    .limit(0, 200)
                    .toList();
            var allUnderSharedRoot = samplePaths.stream()
                    .allMatch(p -> StringUtils.isNotEmpty(p)
                            && Path.of(p).toAbsolutePath().normalize().startsWith(root));
            if (!allUnderSharedRoot || !storageRootResolver.sharedRootExplicit()) {
                log.warn("集群模式下存在{}条 local-abs 历史文件记录，且共享根目录[{}]未覆盖这些绝对路径或未显式配置（根目录可能未在全部节点共享），"
                        + "跨节点读取将失败；请将 {} 配置为各节点共享挂载目录、改用 s3 存储，或开启存量迁移 {} 迁入当前后端",
                        legacyCount, root, ConfigKey.STORAGE_SHARED_ROOT, ConfigKey.STORAGE_MIGRATE_ENABLED);
            } else {
                log.warn("集群模式下存在{}条 local-abs 历史文件记录，依赖共享根目录[{}]在全部节点共享挂载，请确认；也可开启存量迁移 {} 迁入当前后端（{}）",
                        legacyCount, root, ConfigKey.STORAGE_MIGRATE_ENABLED, storageType);
            }
        } catch (Exception e) {
            log.warn("集群存储启动校验异常（不影响启动）：{}", e.getMessage());
        }
    }

    /**
     * 是否历史绝对路径记录（storage_type 为空或 local-abs）
     */
    protected static boolean isLegacyAbsolute(String storageType) {
        return StringUtils.isEmpty(storageType) || IStorageBackend.TYPE_LOCAL_ABS.equals(storageType);
    }

    /**
     * 取本地可读路径
     */
    protected Path localOf(String path, String storageType) {
        if (isLegacyAbsolute(storageType)) {
            return Path.of(path);
        }
        return backendOf(storageType).ensureLocal(path, null);
    }

    /**
     * 删除物理文件（不存在视为成功）
     */
    protected void deletePhysical(String path, String storageType) {
        if (isLegacyAbsolute(storageType)) {
            FileUtil.del(path);
            return;
        }
        backendOf(storageType).delete(path);
    }

    /**
     * 写入字节内容
     */
    protected void storeBytes(String key, byte[] data) {
        currentBackend().put(key, new ByteArrayInputStream(data), data.length, null);
    }

    /**
     * 写入本地文件（流式，不整体载入内存）
     */
    protected void storeFile(String key, File file) {
        currentBackend().put(key, file.toPath(), null);
    }

    /**
     * 写入输入流（调用方负责关闭）
     */
    protected void storeStream(String key, InputStream is, long size) {
        currentBackend().put(key, is, size, null);
    }

    /**
     * 判断文件名是否为 SVG（按扩展名与 MIME 类型推断）。
     *
     * @param fileName 原始文件名
     * @return true 表示推断为 SVG
     */
    static boolean isSvgFileName(String fileName) {
        if (StringUtils.isEmpty(fileName)) {
            return false;
        }
        return FileContentType.SVG.contentType().equals(FileContentType.getContentTypeByFileName(fileName));
    }

    /**
     * 对用于 Content-Disposition 响应头的文件名进行消毒：移除控制字符（0x00-0x1F、0x7F），
     * 防止浏览器在解码 filename* 时把 %0D%0A 等序列还原为 CRLF，造成响应头/钓鱼面。
     * <p>字面量 % 会由 {@link URLEncoder} 与 {@link IFileService#encodeRfc5987(String)} 编码为 %25，
     * 因此无需在消毒阶段对 % 做特殊处理。</p>
     *
     * @param fileName 原始文件名
     * @return 消毒后的文件名
     */
    static String sanitizeFileNameForHeader(String fileName) {
        if (fileName == null) {
            return "";
        }
        return fileName.replaceAll("[\\x00-\\x1f\\x7f]", "_");
    }

    /**
     * 生成新的存储键：file/{yyyy}/{MM}/{dd}/{uuid}
     */
    protected String getNewStorageKey() {
        return StorageKeys.fileKey(LocalDateTime.now());
    }
}
