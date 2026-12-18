package com.openloom.core.service.impl.log.export;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.constant.FileSource;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.log.LogExportInfoDTO;
import com.openloom.core.domain.log.LogExportStage;
import com.openloom.core.domain.log.LogExportStartDTO;
import com.openloom.core.domain.log.LogExportTaskDTO;
import com.openloom.core.domain.log.LogExportTaskStatus;
import com.openloom.core.domain.log.SysLogExportTaskEntity;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.log.ILogFileExportNodeService;
import com.openloom.core.service.log.ILogFileExportService;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 进程日志文件异步导出服务（仅超级管理员，全局单任务，结果保留 24 小时）。
 */
@Component
@Valid
@XSlf4j
public class LogFileExportService implements ILogFileExportService, TableSyncProvider {
    private static final long SNAPSHOT_INTERVAL_MILLIS = 1000;
    private static final long SNAPSHOT_LINE_STEP = 500;
    private static final long ROW_DB_INTERVAL_MILLIS = 3000;
    private static final int TASK_TTL_MINUTES = 30;
    private static final int ERROR_MAX_LENGTH = 500;
    private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final long CLEAN_INTERVAL_MILLIS = 60_000;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IFileService fileService;
    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private ILogFileExportNodeService nodeService;
    @Inject
    private LogFileLocator locator;
    @Inject
    private LogExportProperties properties;
    @Inject
    private LogExportRemoteClient remoteClient;

    private volatile long lastCleanMillis;

    @Override
    public LogExportInfoDTO info() {
        var dto = new LogExportInfoDTO();
        dto.setClusterMode(ClusterUtils.isClusterMode());
        dto.setToday(LogExportDates.today().toString());
        dto.setMaxRangeDays(properties.getMaxRangeDays());
        dto.setKeepHours(properties.getKeepHours());
        return dto;
    }

    @Override
    @Lock(value = LockKey.LOG_FILE_EXPORT, name = "进程日志导出", time = 1)
    public Long start(LogExportStartDTO dto) {
        var userInfo = currentUser();
        AssertUtils.isTrue(userInfo.isSuperAdmin(), "仅超级管理员可导出进程日志");
        if (cacheService.exists(CacheKey.LOG_FILE_EXPORT_RUNNING)) {
            throw new BusinessException(lockedMessage());
        }
        sweepStaleTasks();
        lazyCleanExpired();
        boolean cluster = ClusterUtils.isClusterMode();
        AssertUtils.notNull(dto, "导出参数不能为空");
        var from = LogExportDates.parse(dto.getDateFrom(), "起始日期");
        var to = LogExportDates.parse(dto.getDateTo(), "结束日期");
        AssertUtils.isTrue(!from.isAfter(to), "起始日期不能晚于结束日期");
        var today = LogExportDates.today();
        AssertUtils.isTrue(!to.isAfter(today), "结束日期不能晚于今天");
        var days = ChronoUnit.DAYS.between(from, to) + 1;
        AssertUtils.isTrue(days <= properties.getMaxRangeDays(),
                "日期跨度不能超过 " + properties.getMaxRangeDays() + " 天");
        var taskId = IdUtils.getId();
        var row = new SysLogExportTaskEntity();
        row.setId(taskId);
        row.setUserId(userInfo.getUserId());
        row.setUserName(StringUtils.isEmpty(userInfo.getName()) ? userInfo.getUserName() : userInfo.getName());
        row.setAccount(userInfo.getUserName());
        row.setMode(cluster ? "CLUSTER" : "SINGLE");
        row.setDateFrom(from.toString());
        row.setDateTo(to.toString());
        row.setStatus(LogExportTaskStatus.RUNNING);
        row.setStage(LogExportStage.PREPARING);
        row.setProcessedBytes(0L);
        row.setTotalBytes(0L);
        row.setProcessedLines(0L);
        row.setNodeCount(0);
        row.setEmptyNodeCount(0);
        db.insertable(row).executeRows();
        var task = toTask(row);
        task.setCreateTime(LocalDateTime.now());
        task.setPercent(0);
        task.setExpired(false);
        cacheService.store(CacheKey.LOG_FILE_EXPORT_RUNNING, String.valueOf(taskId), TASK_TTL_MINUTES, TimeUnit.MINUTES);
        cacheService.store(CacheKey.LOG_FILE_EXPORT_TASK + taskId, task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
        ThreadUtils.run(() -> doExport(taskId, userInfo));
        return taskId;
    }

    @Override
    public LogExportTaskDTO current() {
        lazyCleanExpiredThrottled();
        var runningTaskId = cacheService.getString(CacheKey.LOG_FILE_EXPORT_RUNNING);
        if (StringUtils.isNotEmpty(runningTaskId)) {
            var task = cacheService.get(CacheKey.LOG_FILE_EXPORT_TASK + runningTaskId, LogExportTaskDTO.class);
            if (task != null) {
                task.setExpired(task.getExpireTime() != null && LocalDateTime.now().isAfter(task.getExpireTime()));
                return task;
            }
            try {
                var row = db.queryable(SysLogExportTaskEntity.class).whereById(Long.valueOf(runningTaskId)).firstOrNull();
                if (row != null) {
                    return LogExportTaskDTO.from(row);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        var latest = db.queryable(SysLogExportTaskEntity.class)
                .where(t -> t.createTime().ge(LocalDateTime.now().minusHours(properties.getKeepHours())))
                .orderBy(t -> t.createTime().desc())
                .firstOrNull();
        return latest == null ? null : LogExportTaskDTO.from(latest);
    }

    @Override
    public EasyPageResult<LogExportTaskDTO> history(PageInfo query) {
        var pageNum = PageInfo.clampPageNum(query == null ? null : query.getPageNum());
        var pageSize = PageInfo.clampPageSize(query == null ? null : query.getPageSize());
        lazyCleanExpiredThrottled();
        var result = db.queryable(SysLogExportTaskEntity.class)
                .where(t -> t.createTime().ge(LocalDateTime.now().minusHours(properties.getKeepHours())))
                .orderBy(t -> t.createTime().desc())
                .toPageResult(pageNum, pageSize);
        return new DefaultPageResult<>(result.getTotal(),
                result.getData().stream().map(LogExportTaskDTO::from).toList());
    }

    @Override
    public void download(Long taskId) {
        AssertUtils.notNull(taskId, "任务ID不能为空");
        var row = db.queryable(SysLogExportTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(row, "导出任务不存在或已删除");
        AssertUtils.isTrue(row.getStatus() == LogExportTaskStatus.DONE, "导出任务尚未完成，无法下载");
        AssertUtils.notNull(row.getFileId(), "导出文件已过期或不存在，请重新导出");
        if (row.getExpireTime() != null && LocalDateTime.now().isAfter(row.getExpireTime())) {
            throw new BusinessException("导出文件已过期，请重新导出");
        }
        fileService.readToResponse(row.getFileId(), Context.current(), true);
    }

    protected UserInfo currentUser() {
        return AuthSupport.getUserInfoNotNull();
    }

    /**
     * 异步导出主流程
     *
     * @param taskId   任务ID
     * @param userInfo 发起人（异步线程播种登录上下文）
     */
    private void doExport(Long taskId, UserInfo userInfo) {
        AuthSupport.setUserInfo(userInfo, false);
        var state = new ExportState(taskId);
        try {
            var row = db.queryable(SysLogExportTaskEntity.class).whereById(taskId).firstOrNull();
            AssertUtils.notNull(row, "导出任务不存在或已删除");
            state.task = toTask(row);
            state.totalBytes = row.getTotalBytes() == null ? 0L : row.getTotalBytes();
            state.processedBytes = row.getProcessedBytes() == null ? 0L : row.getProcessedBytes();
            state.processedLines = row.getProcessedLines() == null ? 0L : row.getProcessedLines();
            state.lastSnapshotMillis = System.currentTimeMillis();
            state.lastFlushMillis = state.lastSnapshotMillis;
            if ("CLUSTER".equals(row.getMode())) {
                doClusterExport(state, row);
            } else {
                doSingleExport(state, row);
            }
        } catch (Exception e) {
            log.error("进程日志导出失败, taskId: {}", taskId, e);
            failTask(state, errorMessage(e));
        } finally {
            //释放缓存前校验归属：TTL到期后接替的新任务持有运行时不得误删其标记
            cacheService.remove(CacheKey.LOG_FILE_EXPORT_TASK + taskId);
            releaseRunningTask(taskId);
            AuthSupport.clear();
        }
    }

    /**
     * 仅当运行标记仍由本任务持有时才释放（按任务ID比对归属）
     *
     * @param taskId 任务ID
     */
    private void releaseRunningTask(Long taskId) {
        try {
            var holder = cacheService.getString(CacheKey.LOG_FILE_EXPORT_RUNNING);
            if (Objects.equals(holder, String.valueOf(taskId))) {
                cacheService.remove(CacheKey.LOG_FILE_EXPORT_RUNNING);
            }
        } catch (Throwable e) {
            log.warn("==> 释放进程日志导出运行标记失败：{}", e.getMessage());
        }
    }

    private void doSingleExport(ExportState state, SysLogExportTaskEntity row) throws IOException {
        var from = LogExportDates.parse(row.getDateFrom(), "起始日期");
        var to = LogExportDates.parse(row.getDateTo(), "结束日期");
        var files = locator.listForExactRange(from, to);
        AssertUtils.isTrue(!files.isEmpty(), "所选日期范围内未找到进程日志文件");
        long totalBytes = 0;
        for (var ref : files) {
            totalBytes += LogFileLocator.uncompressedSize(ref);
        }
        AssertUtils.isTrue(totalBytes <= properties.getMaxTotalBytes(),
                "日志文件总量超过上限 " + properties.getMaxTotalBytes() + " 字节");
        state.totalBytes = totalBytes;
        state.lastSnapshotMillis = 0;
        state.lastFlushMillis = 0;
        updateProgress(state, LogExportStage.PREPARING, true);
        var tmpDir = resolveTmpDir();
        Files.createDirectories(tmpDir);
        var zip = Files.createTempFile(tmpDir, "openloom-log-export-" + row.getId() + "-", ".zip");
        try {
            state.lastSnapshotMillis = 0;
            state.lastFlushMillis = 0;
            updateProgress(state, LogExportStage.SAVING, true);
            LogExportZipWriter.writeSingle(zip, files);
            long fileSize = Files.size(zip);
            var now = LocalDateTime.now();
            var keepHours = properties.getKeepHours();
            var fileName = "openloom-logs-single-" + from + "-" + to + "-" + now.format(TS_FORMAT) + ".zip";
            var fileId = fileService.save(zip.toFile(), fileName, null, FileSource.LOG_EXPORT, now.plusHours(keepHours));
            state.processedBytes = totalBytes;
            finishSuccess(state, row, fileName, fileId, fileSize, now, now.plusHours(keepHours));
        } finally {
            Files.deleteIfExists(zip);
        }
    }

    private void doClusterExport(ExportState state, SysLogExportTaskEntity row) throws IOException {
        var nodes = nodeRegistry.listNodes();
        AssertUtils.isTrue(nodes != null && !nodes.isEmpty(), "未发现在线集群节点");
        var from = LogExportDates.parse(row.getDateFrom(), "起始日期");
        var to = LogExportDates.parse(row.getDateTo(), "结束日期");
        var dateFrom = from.toString();
        var dateTo = to.toString();
        var fromMillis = LogExportDates.startMillis(from);
        var toMillis = LogExportDates.endExclusiveMillis(to);
        var tmpDir = resolveTmpDir();
        Files.createDirectories(tmpDir);
        var localNodeId = nodeRegistry.getNodeId();
        var sources = new ArrayList<LogExportSource>();
        var tokens = new ArrayList<String>();
        var activeSources = new ArrayList<LogExportSource>();
        int emptyCount = 0;
        long totalBytes = 0;
        try {
            for (var node : nodes) {
                LogExportSource source;
                if (Objects.equals(node.nodeId(), localNodeId)) {
                    source = new LocalFileSource(node.nodeId(), locator, from, to, fromMillis, toMillis, tmpDir);
                } else {
                    var token = nodeService.issueToken(row.getId(), node.nodeId(), resolveLocalIp(node));
                    tokens.add(token);
                    if (StringUtils.isEmpty(node.advertiseUrl())) {
                        throw new BusinessException("节点[" + node.nodeId() + "]缺少对外服务地址，无法拉取日志");
                    }
                    source = new RemoteNodeSource(node.nodeId(), node.advertiseUrl(), token, dateFrom, dateTo,
                            fromMillis, toMillis, tmpDir, remoteClient);
                }
                sources.add(source);
                source.open();
                if (source.totalBytes() <= 0) {
                    emptyCount++;
                } else {
                    totalBytes += source.totalBytes();
                    activeSources.add(source);
                    AssertUtils.isTrue(totalBytes <= properties.getMaxTotalBytes(),
                            "所选日志总量超过上限 " + properties.getMaxTotalBytes() + " 字节");
                }
            }
            AssertUtils.isTrue(totalBytes > 0, "所选日期范围内各节点均无日志文件");
            state.totalBytes = totalBytes;
            state.task.setNodeCount(nodes.size());
            state.task.setEmptyNodeCount(emptyCount);
            state.task.setNodeIds(joinNodeIds(nodes));
            state.lastSnapshotMillis = 0;
            state.lastFlushMillis = 0;
            updateProgress(state, LogExportStage.MERGING, true);
            var zip = Files.createTempFile(tmpDir, "openloom-log-export-" + row.getId() + "-", ".zip");
            try {
                var entryName = "openloom-logs-" + dateFrom + "_" + dateTo + ".log";
                LogExportZipWriter.writeCluster(zip, entryName, out -> {
                    var inputs = activeSources.stream()
                            .map(s -> new LogEventMerger.NodeInput(s.nodeId(), s.events()))
                            .toList();
                    var merged = LogEventMerger.mergeNodes(inputs, fromMillis, toMillis);
                    while (merged.hasNext()) {
                        var nodeEvent = merged.next();
                        try {
                            nodeEvent.event().writeTo(out, "[" + nodeEvent.nodeId() + "] ");
                            state.processedBytes += nodeEvent.event().byteSize();
                            state.processedLines += nodeEvent.event().lineCount();
                            updateProgress(state, LogExportStage.MERGING, false);
                        } finally {
                            nodeEvent.event().close();
                        }
                    }
                });
                long fileSize = Files.size(zip);
                state.lastSnapshotMillis = 0;
                state.lastFlushMillis = 0;
                updateProgress(state, LogExportStage.SAVING, true);
                var now = LocalDateTime.now();
                var keepHours = properties.getKeepHours();
                var fileName = "openloom-logs-cluster-" + dateFrom + "-" + dateTo + "-" + now.format(TS_FORMAT) + ".zip";
                var fileId = fileService.save(zip.toFile(), fileName, null, FileSource.LOG_EXPORT,
                        now.plusHours(keepHours));
                finishSuccess(state, row, fileName, fileId, fileSize, now, now.plusHours(keepHours));
            } finally {
                Files.deleteIfExists(zip);
            }
        } finally {
            for (var source : sources) {
                try {
                    source.close();
                } catch (Exception ignored) {
                }
            }
            for (var token : tokens) {
                try {
                    cacheService.remove(CacheKey.LOG_FILE_EXPORT_TOKEN + token);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 进度刷新：缓存快照节流（≥1s 或 ≥500 行）、DB 落库节流（≥3s），终态/阶段切换强制刷新。
     */
    private void updateProgress(ExportState state, LogExportStage stage, boolean force) {
        state.stage = stage;
        var percent = Math.max(state.percent, computePercent(stage, state.processedBytes, state.totalBytes));
        state.percent = percent;
        var now = System.currentTimeMillis();
        boolean refreshSnapshot = force
                || now - state.lastSnapshotMillis >= SNAPSHOT_INTERVAL_MILLIS
                || state.processedLines - state.lastSnapshotLines >= SNAPSHOT_LINE_STEP;
        if (refreshSnapshot && state.task != null) {
            var task = state.task;
            task.setStage(stage);
            task.setStatus(LogExportTaskStatus.RUNNING);
            task.setProcessedBytes(state.processedBytes);
            task.setTotalBytes(state.totalBytes);
            task.setProcessedLines(state.processedLines);
            task.setPercent(percent);
            cacheService.store(CacheKey.LOG_FILE_EXPORT_TASK + state.taskId, task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
            //续期运行标记前校验归属：仅无持有者或仍由本任务持有时延长，避免覆盖接替任务的标记
            var holder = cacheService.getString(CacheKey.LOG_FILE_EXPORT_RUNNING);
            if (StringUtils.isEmpty(holder) || Objects.equals(holder, String.valueOf(state.taskId))) {
                cacheService.store(CacheKey.LOG_FILE_EXPORT_RUNNING, String.valueOf(state.taskId), TASK_TTL_MINUTES, TimeUnit.MINUTES);
            }
            state.lastSnapshotMillis = now;
            state.lastSnapshotLines = state.processedLines;
        }
        boolean flushRow = force || now - state.lastFlushMillis >= ROW_DB_INTERVAL_MILLIS;
        if (flushRow) {
            var lines = state.processedLines;
            var bytes = state.processedBytes;
            var total = state.totalBytes;
            var nodeCount = state.task == null ? null : state.task.getNodeCount();
            var emptyCount = state.task == null ? null : state.task.getEmptyNodeCount();
            var nodeIds = state.task == null ? null : state.task.getNodeIds();
            db.updatable(SysLogExportTaskEntity.class)
                    .setColumns(t -> {
                        t.stage().set(stage);
                        t.processedBytes().set(bytes);
                        t.totalBytes().set(total);
                        t.processedLines().set(lines);
                        if (nodeCount != null) {
                            t.nodeCount().set(nodeCount);
                        }
                        if (emptyCount != null) {
                            t.emptyNodeCount().set(emptyCount);
                        }
                        if (nodeIds != null) {
                            t.nodeIds().set(nodeIds);
                        }
                        t.updateTime().set(LocalDateTime.now());
                    })
                    .where(t -> t.id().eq(state.taskId))
                    .executeRows();
            state.lastFlushMillis = now;
        }
    }

    private int computePercent(LogExportStage stage, long processed, long total) {
        if (stage == LogExportStage.DONE) {
            return 100;
        }
        if (stage == LogExportStage.FAILED) {
            return 0;
        }
        if (stage == LogExportStage.SAVING) {
            return 95;
        }
        if (stage != LogExportStage.MERGING || total <= 0) {
            return 0;
        }
        return (int) Math.min(94L, processed * 100L / total);
    }

    private void finishSuccess(ExportState state, SysLogExportTaskEntity row, String fileName, Long fileId,
                               long fileSize, LocalDateTime finishTime, LocalDateTime expireTime) {
        state.stage = LogExportStage.DONE;
        state.percent = 100;
        if (state.task != null) {
            state.task.setStatus(LogExportTaskStatus.DONE);
            state.task.setStage(LogExportStage.DONE);
            state.task.setProcessedBytes(state.processedBytes);
            state.task.setTotalBytes(state.totalBytes);
            state.task.setProcessedLines(state.processedLines);
            state.task.setTotalBytes(Math.max(state.totalBytes, state.processedBytes));
            state.task.setFileName(fileName);
            state.task.setFileSize(fileSize);
            state.task.setPercent(100);
            state.task.setFinishTime(finishTime);
            state.task.setExpireTime(expireTime);
            state.task.setExpired(false);
            cacheService.store(CacheKey.LOG_FILE_EXPORT_TASK + state.taskId, state.task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
        }
        row.setStatus(LogExportTaskStatus.DONE);
        row.setStage(LogExportStage.DONE);
        row.setProcessedBytes(state.processedBytes);
        row.setTotalBytes(Math.max(state.totalBytes, state.processedBytes));
        row.setProcessedLines(state.processedLines);
        if (state.task != null) {
            row.setNodeCount(state.task.getNodeCount());
            row.setEmptyNodeCount(state.task.getEmptyNodeCount());
            row.setNodeIds(state.task.getNodeIds());
        }
        row.setFileName(fileName);
        row.setFileId(fileId);
        row.setFileSize(fileSize);
        row.setFinishTime(finishTime);
        row.setExpireTime(expireTime);
        row.setError(null);
        db.updatable(row).executeRows();
    }

    private void failTask(ExportState state, String error) {
        state.stage = LogExportStage.FAILED;
        var now = LocalDateTime.now();
        if (state.task != null) {
            var task = state.task;
            task.setStatus(LogExportTaskStatus.FAILED);
            task.setStage(LogExportStage.FAILED);
            task.setProcessedBytes(state.processedBytes);
            task.setProcessedLines(state.processedLines);
            task.setError(error);
            task.setPercent(0);
            task.setFinishTime(now);
            cacheService.store(CacheKey.LOG_FILE_EXPORT_TASK + state.taskId, task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
        }
        var row = db.queryable(SysLogExportTaskEntity.class).whereById(state.taskId).firstOrNull();
        if (row == null) {
            return;
        }
        row.setStatus(LogExportTaskStatus.FAILED);
        row.setStage(LogExportStage.FAILED);
        row.setProcessedBytes(state.processedBytes);
        row.setProcessedLines(state.processedLines);
        row.setError(error);
        row.setFinishTime(now);
        db.updatable(row).executeRows();
    }

    private void sweepStaleTasks() {
        db.updatable(SysLogExportTaskEntity.class)
                .setColumns(t -> {
                    t.status().set(LogExportTaskStatus.FAILED);
                    t.stage().set(LogExportStage.FAILED);
                    t.error().set("任务中断（服务异常终止）");
                    t.finishTime().set(LocalDateTime.now());
                })
                .where(t -> t.status().eq(LogExportTaskStatus.RUNNING))
                .where(t -> t.updateTime().lt(LocalDateTime.now().minusMinutes(TASK_TTL_MINUTES)))
                .executeRows();
    }

    private void lazyCleanExpiredThrottled() {
        var now = System.currentTimeMillis();
        if (now - lastCleanMillis < CLEAN_INTERVAL_MILLIS) {
            return;
        }
        lastCleanMillis = now;
        try {
            lazyCleanExpired();
        } catch (Exception e) {
            log.warn("清理过期进程日志导出任务失败（忽略）：{}", e.getMessage());
        }
    }

    private void lazyCleanExpired() {
        var now = LocalDateTime.now();
        var expired = db.queryable(SysLogExportTaskEntity.class)
                .where(t -> t.expireTime().isNotNull())
                .where(t -> t.expireTime().lt(now))
                .toList();
        if (expired.isEmpty()) {
            return;
        }
        var ids = new ArrayList<Long>(expired.size());
        for (var row : expired) {
            if (row.getFileId() != null) {
                try {
                    fileService.delete(row.getFileId());
                } catch (Exception ignored) {
                }
            }
            ids.add(row.getId());
        }
        if (!ids.isEmpty()) {
            db.deletable(SysLogExportTaskEntity.class).whereByIds(ids).executeRows();
        }
    }

    private LogExportTaskDTO toTask(SysLogExportTaskEntity row) {
        var task = new LogExportTaskDTO();
        task.setTaskId(row.getId());
        task.setUserId(row.getUserId());
        task.setUserName(row.getUserName());
        task.setAccount(row.getAccount());
        task.setMode(row.getMode());
        task.setDateFrom(row.getDateFrom());
        task.setDateTo(row.getDateTo());
        task.setStatus(row.getStatus());
        task.setStage(row.getStage());
        task.setProcessedBytes(row.getProcessedBytes() == null ? 0L : row.getProcessedBytes());
        task.setTotalBytes(row.getTotalBytes() == null ? 0L : row.getTotalBytes());
        task.setProcessedLines(row.getProcessedLines() == null ? 0L : row.getProcessedLines());
        task.setNodeCount(row.getNodeCount());
        task.setEmptyNodeCount(row.getEmptyNodeCount());
        task.setNodeIds(row.getNodeIds());
        task.setFileName(row.getFileName());
        task.setFileSize(row.getFileSize());
        task.setError(row.getError());
        task.setCreateTime(row.getCreateTime());
        task.setFinishTime(row.getFinishTime());
        task.setExpireTime(row.getExpireTime());
        task.setPercent(LogExportTaskDTO.computePercent(row.getStatus(), row.getStage(),
                task.getProcessedBytes(), task.getTotalBytes()));
        task.setExpired(row.getExpireTime() != null && LocalDateTime.now().isAfter(row.getExpireTime()));
        return task;
    }

    private String lockedMessage() {
        var runningTaskId = cacheService.getString(CacheKey.LOG_FILE_EXPORT_RUNNING);
        LogExportTaskDTO task = null;
        if (StringUtils.isNotEmpty(runningTaskId)) {
            task = cacheService.get(CacheKey.LOG_FILE_EXPORT_TASK + runningTaskId, LogExportTaskDTO.class);
        }
        if (task == null || StringUtils.isEmpty(task.getUserName())) {
            return "已有进程日志导出任务正在执行，请稍后再试";
        }
        var suffix = StringUtils.isEmpty(task.getAccount()) ? "" : "(" + task.getAccount() + ")";
        return "已有进程日志导出任务正在由" + task.getUserName() + suffix + "执行，请稍后再试";
    }

    private String errorMessage(Exception e) {
        var msg = e.getMessage();
        var text = StringUtils.isEmpty(msg) ? e.getClass().getSimpleName() : msg;
        return text.length() > ERROR_MAX_LENGTH ? text.substring(0, ERROR_MAX_LENGTH) : text;
    }

    private Path resolveTmpDir() {
        var dir = properties.getTmpDir();
        if (StringUtils.isEmpty(dir)) {
            return Path.of(System.getProperty("java.io.tmpdir"));
        }
        return Path.of(dir);
    }

    private static String joinNodeIds(List<NodeInfo> nodes) {
        var sb = new StringBuilder();
        for (var node : nodes) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(node.nodeId());
            if (sb.length() > 1000) {
                return sb.substring(0, 1000);
            }
        }
        return sb.toString();
    }

    /**
     * 解析协调节点访问目标节点时实际使用的源IP（令牌IP绑定用）
     */
    private String resolveLocalIp(NodeInfo node) {
        try {
            String host = node.host();
            int port = node.port();
            if (StringUtils.isEmpty(host) && StringUtils.isNotEmpty(node.advertiseUrl())) {
                var uri = URI.create(node.advertiseUrl());
                host = uri.getHost();
                if (port <= 0) {
                    port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
                }
            }
            if (StringUtils.isNotEmpty(host)) {
                try (var socket = new DatagramSocket()) {
                    socket.connect(InetAddress.getByName(host), port > 0 ? port : 80);
                    var local = socket.getLocalAddress();
                    if (local != null && !local.isAnyLocalAddress()) {
                        return local.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        for (var ip : IpUtils.getLocal()) {
            if (!ip.startsWith("127.") && !"::1".equals(ip)) {
                return ip;
            }
        }
        return "127.0.0.1";
    }

    /**
     * 异步导出运行期状态
     */
    private static final class ExportState {
        final Long taskId;
        LogExportTaskDTO task;
        LogExportStage stage = LogExportStage.PREPARING;
        long processedBytes;
        long totalBytes;
        long processedLines;
        long lastSnapshotMillis;
        long lastSnapshotLines;
        long lastFlushMillis;
        int percent;

        ExportState(Long taskId) {
            this.taskId = taskId;
        }
    }

    public static final Class<?>[] SYNC_TABLES = {SysLogExportTaskEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
