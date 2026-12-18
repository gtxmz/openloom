package com.openloom.core.service.impl.bizQuery;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.domain.bizData.BizDataExportQuery;
import com.openloom.core.domain.bizQuery.BizExportFile;
import com.openloom.core.domain.bizQuery.BizExportTaskDTO;
import com.openloom.core.domain.bizQuery.BizExportTaskStatus;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.bizQuery.SysBizExportTaskDTO;
import com.openloom.core.domain.bizQuery.SysBizExportTaskEntity;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.bizQuery.IBizExportTaskService;
import com.openloom.core.service.bizQuery.IBizQueryPlanService;
import com.openloom.core.service.bizQuery.IBizQueryService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 业务列表导出任务服务（异步导出：全局同一时刻仅一个任务，记录与文件仅发起人本人可见）。
 *
 * <p>并发控制分两层：{@code @Lock} 只串行化「检查运行标记 + 建任务行 + 置标记」，异步导出在锁外执行；
 * 运行标记 {@link CacheKey#BIZ_EXPORT_RUNNING} 承担实际互斥，带 TTL 兜底进程异常终止。
 * 进度快照写缓存（≥1 秒或 ≥500 行一次并续期运行标记）、写库（≥3 秒一次）两级节流，终态无条件写库。</p>
 *
 * <p>异步线程不继承 Solon 上下文与 AuthSupport 的 ThreadLocal，导出前必须播种登录用户（含租户），
 * 否则审计字段填充失败或跨租户读写；请求参数从任务行 requestJson 反序列化重建，不依赖原线程对象。</p>
 */
@Component
@Valid
@XSlf4j
public class BizExportTaskService implements IBizExportTaskService, TableSyncProvider {
    /**
     * 缓存快照的最小刷新间隔（毫秒）
     */
    private static final long SNAPSHOT_INTERVAL_MILLIS = 1000;
    /**
     * 缓存快照的最小行数增量（累计行数）
     */
    private static final int SNAPSHOT_ROW_STEP = 500;
    /**
     * 进度落库的最小间隔（毫秒）
     */
    private static final long ROW_DB_INTERVAL_MILLIS = 3000;
    /**
     * 运行标记与任务快照的存活时长（分钟）：进度推进时续期，进程异常终止时到期自动释放
     */
    private static final int TASK_TTL_MINUTES = 30;
    /**
     * 失败原因落库的最大长度（与实体列宽一致）
     */
    private static final int ERROR_MAX_LENGTH = 500;

    @Inject
    protected IBizQueryService bizQueryService;
    @Inject
    protected IBizQueryPlanService bizQueryPlanService;
    @Inject
    protected BizModelMetaService metaService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IFileService fileService;
    @Inject
    protected EasyEntityQuery db;

    /**
     * 进度节流状态：按任务ID隔离，避免并发/接替任务相互污染节流窗口与累计行数
     */
    private final Map<Long, ProgressState> progressStates = new ConcurrentHashMap<>();

    @Override
    @Lock(value = LockKey.BIZ_DATA_EXPORT, name = "业务导出", time = 1)
    public Long exportStart(BizDataExportQuery query) {
        AssertUtils.notNull(query, "导出参数不能为空");
        var userInfo = currentUser();
        //运行标记兜底防并发：@Lock仅串行化下面的检查与置位，异步任务本身在锁外执行
        if (cacheService.exists(CacheKey.BIZ_EXPORT_RUNNING)) {
            throw new BusinessException(lockedMessage());
        }
        //清扫陈年RUNNING行：进程异常终止时finally不执行，行会停在RUNNING（判定阈值与运行标记TTL对齐）
        sweepStaleTasks();
        var modelId = query.getPlanId() == null ? query.getModelId() : bizQueryService.planModelId(query.getPlanId());
        AssertUtils.notNull(modelId, "模型ID不能为空");
        query.setModelId(modelId);
        //站点根地址只在请求线程可得（异步线程无Context），随请求快照传给导出链路拼附件超链接
        query.setBaseUrl(resolveBaseUrl());
        BizQueryPlanDTO plan = null;
        if (query.getPlanId() != null) {
            plan = bizQueryPlanService.getById(query.getPlanId());
            AssertUtils.notNull(plan, "查询方案不存在或已删除");
        }
        var meta = metaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型不存在或已删除");
        var taskId = IdUtils.getId();
        //历史持久化：任务行落库（运行期进度走缓存快照，终态由doExport收尾）
        var row = new SysBizExportTaskEntity();
        row.setId(taskId);
        row.setUserId(userInfo.getUserId());
        row.setUserName(userInfo.getName());
        row.setModelId(modelId);
        row.setModelName(meta.getModel().getName());
        row.setPlanId(query.getPlanId());
        row.setPlanName(plan == null ? null : plan.getName());
        row.setStatus(BizExportTaskStatus.RUNNING);
        row.setProcessedRows(0L);
        row.setRequestJson(JsonUtils.serialize(query));
        db.insertable(row).executeRows();
        var task = new BizExportTaskDTO();
        task.setTaskId(taskId);
        task.setUserId(userInfo.getUserId());
        task.setUserName(userInfo.getName());
        task.setAccount(userInfo.getUserName());
        task.setModelId(modelId);
        task.setModelName(row.getModelName());
        task.setPlanId(query.getPlanId());
        task.setPlanName(row.getPlanName());
        task.setMode(plan == null ? null : plan.getMode());
        task.setStatus(BizExportTaskStatus.RUNNING);
        task.setProcessedRows(0L);
        //进度节流窗口与行数按任务重置
        var state = new ProgressState();
        state.snapshotMillis = System.currentTimeMillis();
        state.rowFlushMillis = state.snapshotMillis;
        progressStates.put(taskId, state);
        //运行标记带TTL兜底：进程异常宕机后到期自动释放
        cacheService.store(CacheKey.BIZ_EXPORT_RUNNING, taskId, TASK_TTL_MINUTES, TimeUnit.MINUTES);
        saveSnapshot(task);
        ThreadUtils.run(() -> doExport(taskId, userInfo));
        return taskId;
    }

    /**
     * 解析本次请求的站点根地址：协议 + 域名（或 Host 头）+ 非默认端口。
     * <p>异步导出线程没有 Solon 上下文，域名只能在发起请求时固化进导出快照；
     * 前端代理前缀（如 /api）不属于后端地址，这里不拼。Solon 无独立上下文路径，故不再追加。</p>
     *
     * @return 站点根地址；请求上下文或域名缺失时返回 null（附件链接随之降级为纯文本）
     */
    protected String resolveBaseUrl() {
        var ctx = Context.current();
        if (ctx == null) {
            return null;
        }
        var uri = ctx.uri();
        var scheme = StringUtils.isNotEmpty(uri.getScheme()) ? uri.getScheme() : "http";
        var host = uri.getHost();
        var port = uri.getPort();
        var sb = new StringBuilder(scheme).append("://");
        if (StringUtils.isNotEmpty(host)) {
            sb.append(host);
            var defaultPort = ("https".equalsIgnoreCase(scheme) && port == 443)
                    || ("http".equalsIgnoreCase(scheme) && port == 80);
            if (port > 0 && !defaultPort) {
                sb.append(':').append(port);
            }
        } else if (StringUtils.isNotEmpty(ctx.header("Host"))) {
            //反向代理下的相对URI没有host，按Host头整体拼接（已含端口）
            sb.append(ctx.header("Host"));
        } else {
            return null;
        }
        return sb.toString();
    }

    @Override
    public BizExportTaskDTO exportCurrent() {
        var userInfo = currentUser();
        var runningTaskId = cacheService.getString(CacheKey.BIZ_EXPORT_RUNNING);
        if (StringUtils.isEmpty(runningTaskId)) {
            return null;
        }
        var task = cacheService.get(CacheKey.BIZ_EXPORT_TASK + runningTaskId, BizExportTaskDTO.class);
        if (task == null) {
            //运行标记在而快照丢失（缓存被清）时从持久化行兜底
            var row = db.queryable(SysBizExportTaskEntity.class).whereById(Long.valueOf(runningTaskId)).firstOrNull();
            if (row == null) {
                return null;
            }
            task = toTask(row);
        }
        //进行中任务只对发起人本人可见（全局互斥，但他人任务不下发）
        return Objects.equals(task.getUserId(), userInfo.getUserId()) ? task : null;
    }

    @Override
    public EasyPageResult<SysBizExportTaskDTO> exportHistory(PageInfo query) {
        var userInfo = currentUser();
        //本人隔离：历史记录只查当前登录人
        var result = db.queryable(SysBizExportTaskEntity.class)
                .where(t -> t.userId().eq(userInfo.getUserId()))
                .orderBy(t -> t.createTime().desc())
                .toPageResult(query.getPageNum(), query.getPageSize());
        //实体审计字段被@JsonField(encode=false)从JSON剔除，出参须走DTO透出createTime等展示字段；fileId为内部凭据不在DTO范围
        return new DefaultPageResult<>(result.getTotal(),
                result.getData().stream().map(SysBizExportTaskDTO::from).toList());
    }

    @Override
    public void exportClear() {
        var userInfo = currentUser();
        //仅清本人记录（本人隔离由查询条件保证）
        var rows = db.queryable(SysBizExportTaskEntity.class)
                .where(t -> t.userId().eq(userInfo.getUserId()))
                .toList();
        //运行中任务行不属于历史（全局同一时刻至多一个，可能属于他人），进行中任务不受清空影响
        var finished = rows.stream()
                .filter(row -> row.getStatus() != BizExportTaskStatus.RUNNING)
                .toList();
        if (finished.isEmpty()) {
            return;
        }
        //先删托管文件再删记录，避免残留指向已删文件的记录
        finished.forEach(row -> {
            if (row.getFileId() != null) {
                fileService.delete(row.getFileId());
            }
        });
        db.deletable(SysBizExportTaskEntity.class)
                .whereByIds(finished.stream().map(SysBizExportTaskEntity::getId).toList())
                .executeRows();
    }

    @Override
    public SysBizExportTaskEntity exportDownload(Long taskId) {
        AssertUtils.notNull(taskId, "任务ID不能为空");
        var userInfo = currentUser();
        var row = db.queryable(SysBizExportTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(row, "导出任务不存在或已删除");
        AssertUtils.isTrue(Objects.equals(row.getUserId(), userInfo.getUserId()), "无权下载他人的导出文件");
        AssertUtils.isTrue(row.getStatus() == BizExportTaskStatus.DONE, "导出任务尚未完成，无法下载");
        AssertUtils.notNull(row.getFileId(), "导出文件已过期或不存在，请重新导出");
        return row;
    }

    /**
     * 当前登录用户（请求线程内调用）：抽成实例方法以便单测注入登录上下文
     *
     * @return 登录用户
     */
    protected UserInfo currentUser() {
        return AuthSupport.getUserInfoNotNull();
    }

    /**
     * 导出主流程（ThreadUtils 异步线程中执行）：播种登录上下文 → 重建请求 → 导出 → 终态写库。
     *
     * @param taskId   任务ID
     * @param userInfo 发起人信息（用于在异步线程中播种登录与租户上下文）
     */
    private void doExport(Long taskId, UserInfo userInfo) {
        //异步线程播种当前登录用户与租户上下文（不写缓存）
        AuthSupport.setUserInfo(userInfo, false);
        try {
            var row = db.queryable(SysBizExportTaskEntity.class).whereById(taskId).firstOrNull();
            AssertUtils.notNull(row, "导出任务不存在或已删除");
            var query = JsonUtils.<BizDataExportQuery>deserialize(row.getRequestJson(), BizDataExportQuery.class);
            AssertUtils.notNull(query, "导出任务参数已损坏");
            var file = bizQueryService.exportToFile(query, rows -> onProgress(taskId, rows));
            finishTask(taskId, BizExportTaskStatus.DONE, file, null);
        } catch (Exception e) {
            log.error("业务导出失败, taskId: {}", taskId, e);
            finishTask(taskId, BizExportTaskStatus.FAILED, null, errorMessage(e));
        } finally {
            //释放缓存前校验归属：TTL到期后接替的新任务持有运行时不得误删其标记
            cacheService.remove(CacheKey.BIZ_EXPORT_TASK + taskId);
            releaseRunningTask(taskId);
            progressStates.remove(taskId);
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
            var holder = cacheService.getString(CacheKey.BIZ_EXPORT_RUNNING);
            if (Objects.equals(holder, String.valueOf(taskId))) {
                cacheService.remove(CacheKey.BIZ_EXPORT_RUNNING);
            }
        } catch (Throwable e) {
            log.warn("==> 释放业务导出运行标记失败：{}", e.getMessage());
        }
    }

    /**
     * 进度回调（每批一次）：缓存快照按时间或行数节流并续期运行标记，持久化行按时间节流。
     *
     * @param taskId 任务ID
     * @param rows   已处理的累计行数
     */
    private void onProgress(Long taskId, int rows) {
        var state = progressStates.get(taskId);
        if (state == null) {
            return;
        }
        state.processedRows = rows;
        var now = System.currentTimeMillis();
        if (shouldRefreshSnapshot(now, state.snapshotMillis, rows, state.snapshotRows)) {
            var task = cacheService.get(CacheKey.BIZ_EXPORT_TASK + taskId, BizExportTaskDTO.class);
            if (task != null) {
                task.setProcessedRows((long) rows);
                cacheService.store(CacheKey.BIZ_EXPORT_TASK + taskId, task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
                renewRunningTask(taskId);
            }
            state.snapshotMillis = now;
            state.snapshotRows = rows;
        }
        if (shouldFlushRows(now, state.rowFlushMillis)) {
            flushRows(taskId, state.processedRows);
            state.rowFlushMillis = now;
        }
    }

    /**
     * 续期运行标记：仅无持有者或仍由本任务持有时延长，避免 TTL 过期后覆盖接替任务的标记
     *
     * @param taskId 任务ID
     */
    private void renewRunningTask(Long taskId) {
        var holder = cacheService.getString(CacheKey.BIZ_EXPORT_RUNNING);
        if (StringUtils.isEmpty(holder) || Objects.equals(holder, String.valueOf(taskId))) {
            cacheService.store(CacheKey.BIZ_EXPORT_RUNNING, taskId, TASK_TTL_MINUTES, TimeUnit.MINUTES);
        }
    }

    /**
     * 缓存快照是否需要刷新：距上次刷新达到最小间隔，或累计行数增量达到最小步长
     *
     * @param nowMillis 当前时间（毫秒）
     * @param lastMillis 上次刷新时间（毫秒）
     * @param rows      当前累计行数
     * @param lastRows  上次刷新时的累计行数
     * @return true=需要刷新
     */
    static boolean shouldRefreshSnapshot(long nowMillis, long lastMillis, long rows, long lastRows) {
        return nowMillis - lastMillis >= SNAPSHOT_INTERVAL_MILLIS || rows - lastRows >= SNAPSHOT_ROW_STEP;
    }

    /**
     * 进度是否需要落库：距上次落库达到最小间隔
     *
     * @param nowMillis 当前时间（毫秒）
     * @param lastMillis 上次落库时间（毫秒）
     * @return true=需要落库
     */
    static boolean shouldFlushRows(long nowMillis, long lastMillis) {
        return nowMillis - lastMillis >= ROW_DB_INTERVAL_MILLIS;
    }

    /**
     * 刷新持久化行的已处理行数与活跃时间（表达式更新不经过实体更新拦截器，updateTime 显式直设）
     *
     * @param taskId 任务ID
     * @param rows   已处理的累计行数
     */
    private void flushRows(Long taskId, long rows) {
        db.updatable(SysBizExportTaskEntity.class)
                .setColumns(t -> {
                    t.processedRows().set(rows);
                    t.updateTime().set(LocalDateTime.now());
                })
                .where(t -> t.id().eq(taskId))
                .executeRows();
    }

    /**
     * 任务终态同步到持久化行（实体更新，审计字段由拦截器补全；异步线程已播种登录上下文）
     *
     * @param taskId 任务ID
     * @param status 终态（DONE/FAILED）
     * @param file   导出文件句柄（失败时为 null）
     * @param error  失败原因（成功时为 null）
     */
    void finishTask(Long taskId, BizExportTaskStatus status, BizExportFile file, String error) {
        var row = db.queryable(SysBizExportTaskEntity.class).whereById(taskId).firstOrNull();
        if (row == null) {
            return;
        }
        row.setStatus(status);
        var state = progressStates.get(taskId);
        row.setProcessedRows(state == null ? 0L : state.processedRows);
        row.setFileName(file == null ? null : file.fileName());
        row.setFileId(file == null ? null : file.fileId());
        row.setError(error);
        db.updatable(row).executeRows();
    }

    /**
     * 保存任务快照到缓存（每次刷新TTL）
     *
     * @param task 任务快照
     */
    private void saveSnapshot(BizExportTaskDTO task) {
        cacheService.store(CacheKey.BIZ_EXPORT_TASK + task.getTaskId(), task, TASK_TTL_MINUTES, TimeUnit.MINUTES);
    }

    /**
     * 清扫陈年的 RUNNING 任务行（进程异常终止时 finally 不执行所致），置为失败便于历史口径完整
     */
    private void sweepStaleTasks() {
        db.updatable(SysBizExportTaskEntity.class)
                .setColumns(t -> {
                    t.status().set(BizExportTaskStatus.FAILED);
                    t.error().set("任务中断（服务异常终止）");
                })
                .where(t -> t.status().eq(BizExportTaskStatus.RUNNING))
                .where(t -> t.updateTime().lt(LocalDateTime.now().minusMinutes(TASK_TTL_MINUTES)))
                .executeRows();
    }

    /**
     * 持久化行转换为任务快照（exportCurrent 缓存丢失时的兜底路径）
     *
     * @param row 任务行
     * @return 任务快照
     */
    private BizExportTaskDTO toTask(SysBizExportTaskEntity row) {
        var task = new BizExportTaskDTO();
        task.setTaskId(row.getId());
        task.setUserId(row.getUserId());
        task.setUserName(row.getUserName());
        task.setModelId(row.getModelId());
        task.setModelName(row.getModelName());
        task.setPlanId(row.getPlanId());
        task.setPlanName(row.getPlanName());
        task.setStatus(row.getStatus());
        task.setProcessedRows(row.getProcessedRows() == null ? 0L : row.getProcessedRows());
        task.setFileName(row.getFileName());
        task.setError(row.getError());
        return task;
    }

    /**
     * 取得指定任务的进度节流状态（不存在时创建，供进度回调与单测使用）
     *
     * @param taskId 任务ID
     * @return 进度节流状态
     */
    ProgressState progressState(Long taskId) {
        return progressStates.computeIfAbsent(taskId, _ -> new ProgressState());
    }

    /**
     * 单任务进度节流状态（按任务ID隔离）
     */
    static final class ProgressState {
        /**
         * 上次刷新缓存快照的时间（毫秒）
         */
        volatile long snapshotMillis;
        /**
         * 上次刷新缓存快照时的已处理行数
         */
        volatile long snapshotRows;
        /**
         * 上次进度落库的时间（毫秒）
         */
        volatile long rowFlushMillis;
        /**
         * 当前任务的已处理行数（导出结果报告行数，终态写库用）
         */
        volatile long processedRows;
    }

    /**
     * 并发冲突文案（与平台锁提示同格式）：从运行标记对应的快照取发起人姓名与账号
     *
     * @return 提示文案
     */
    private String lockedMessage() {
        var runningTaskId = cacheService.getString(CacheKey.BIZ_EXPORT_RUNNING);
        var task = StringUtils.isEmpty(runningTaskId) ? null
                : cacheService.get(CacheKey.BIZ_EXPORT_TASK + runningTaskId, BizExportTaskDTO.class);
        return lockMessage(task == null ? null : task.getUserName(), task == null ? null : task.getAccount());
    }

    /**
     * 并发冲突文案（与平台锁提示同格式）；发起人未知时退化为通用提示
     *
     * @param userName 发起人姓名
     * @param account  发起人账号
     * @return 提示文案
     */
    static String lockMessage(String userName, String account) {
        if (StringUtils.isEmpty(userName)) {
            return "数据[业务导出]被他人锁定，请稍后再试";
        }
        var suffix = StringUtils.isEmpty(account) ? "" : "(" + account + ")";
        return "数据[业务导出]被" + userName + suffix + "锁定，请稍后再试";
    }

    /**
     * 失败原因归一化并截断到列宽
     *
     * @param e 异常
     * @return 失败原因
     */
    private String errorMessage(Exception e) {
        var msg = e.getMessage();
        var text = StringUtils.isEmpty(msg) ? e.getClass().getSimpleName() : msg;
        return text.length() > ERROR_MAX_LENGTH ? text.substring(0, ERROR_MAX_LENGTH) : text;
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizExportTaskEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
