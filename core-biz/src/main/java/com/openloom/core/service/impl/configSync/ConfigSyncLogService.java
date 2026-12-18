package com.openloom.core.service.impl.configSync;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncBootstrapResult;
import com.openloom.core.domain.configSync.SyncExportResult;
import com.openloom.core.domain.configSync.SyncLogAction;
import com.openloom.core.domain.configSync.SyncLogDetailDTO;
import com.openloom.core.domain.configSync.SyncLogListDTO;
import com.openloom.core.domain.configSync.SyncLogPayload;
import com.openloom.core.domain.configSync.SyncLogQuery;
import com.openloom.core.domain.configSync.SyncManifest;
import com.openloom.core.domain.configSync.SyncPackage;
import com.openloom.core.domain.configSync.SysConfigSyncLogEntity;
import com.openloom.core.domain.configSync.SysConfigSyncSourceEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.configSync.IConfigSyncLogService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * 配置同步记录服务实现：一次同步一条主记录，对象明细存主表 JSON 字段。
 * <p>
 * 特殊写入口径：记录表的审计列由本服务显式填充并跳过审计拦截器（{@link EasyQueryConfigType#IGNORE_AUDIT}）——
 * 正式区接收端没有登录态，靠拦截器填充 createBy/createTime 会直接失败；操作人看 operatorName/targetAccount。
 */
@XSlf4j
@Component
@Valid
public class ConfigSyncLogService implements IConfigSyncLogService, TableSyncProvider {
    /**
     * 本服务负责建表同步的实体
     */
    public static final Class<?>[] SYNC_TABLES = {SysConfigSyncLogEntity.class};

    @Inject
    private EasyEntityQuery db;
    @Inject
    private IFileService fileService;

    /**
     * {@inheritDoc}
     */
    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void recordExport(SyncExportResult result, long started, RuntimeException error) {
        try {
            var payload = error == null ? SyncLogPayload.ofExport(result) : SyncLogPayload.ofFailure(error);
            write(SyncLogAction.EXPORT, payload, started, currentOperator(), null, null, null, null);
        } catch (Throwable e) {
            log.error("[配置同步] 写同步记录失败，动作={}", SyncLogAction.EXPORT, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void recordExecute(Long sourceId, SyncApplyResult result, long started, RuntimeException error) {
        try {
            var target = sourceId == null ? null
                    : db.queryable(SysConfigSyncSourceEntity.class).whereById(sourceId).firstOrNull();
            var payload = error == null ? SyncLogPayload.ofApply(result) : SyncLogPayload.ofFailure(error);
            write(SyncLogAction.EXECUTE, payload, started, currentOperator(), null,
                    result == null ? null : result.getManifest(),
                    target == null ? null : target.getName(),
                    target == null ? null : target.getUrl());
        } catch (Throwable e) {
            log.error("[配置同步] 写同步记录失败，动作={}", SyncLogAction.EXECUTE, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void recordReceive(String account, SyncPackage pkg, SyncApplyResult result, long started, RuntimeException error) {
        try {
            var payload = error == null ? SyncLogPayload.ofApply(result) : SyncLogPayload.ofFailure(error);
            var manifest = result != null && result.getManifest() != null ? result.getManifest()
                    : (pkg == null ? null : pkg.getManifest());
            write(SyncLogAction.RECEIVE, payload, started, null, account, manifest, null, null);
        } catch (Throwable e) {
            log.error("[配置同步] 写同步记录失败，动作={}", SyncLogAction.RECEIVE, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void recordImport(Long fileId, SyncApplyResult result, long started, RuntimeException error) {
        try {
            var fileName = fileId == null ? null : fileService.getName(fileId);
            var payload = error == null ? SyncLogPayload.ofApply(result, fileName) : SyncLogPayload.ofFailure(error);
            var operator = currentOperator();
            write(SyncLogAction.IMPORT, payload, started, operator, operator,
                    result == null ? null : result.getManifest(), null, null);
        } catch (Throwable e) {
            log.error("[配置同步] 写同步记录失败，动作={}", SyncLogAction.IMPORT, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void recordBootstrap(SyncBootstrapResult result, long started, RuntimeException error) {
        try {
            var payload = error == null ? SyncLogPayload.ofBootstrap(result) : SyncLogPayload.ofFailure(error);
            var operator = currentOperator();
            write(SyncLogAction.RESET, payload, started, operator, operator, null, null, null);
        } catch (Throwable e) {
            log.error("[配置同步] 写同步记录失败，动作={}", SyncLogAction.RESET, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public EasyPageResult<SyncLogListDTO> page(SyncLogQuery query) {
        var queryable = db.queryable(SysConfigSyncLogEntity.class);
        if (StringUtils.isNotEmpty(query.getAction())) {
            queryable = queryable.where(log -> log.action().eq(query.getAction()));
        }
        if (query.getSuccess() != null) {
            var success = query.getSuccess();
            queryable = queryable.where(log -> log.success().eq(success));
        }
        var keyword = StringUtils.isEmpty(query.getKeyword()) ? null : query.getKeyword().trim();
        if (StringUtils.isNotEmpty(keyword)) {
            queryable = queryable.where(log -> log.or(() -> {
                log.operatorName().like(keyword);
                log.targetAccount().like(keyword);
                log.sourceName().like(keyword);
                log.targetName().like(keyword);
            }));
        }
        var range = dayRange(query.getDateRange());
        if (range != null) {
            queryable = queryable.where(log -> {
                log.createTime().ge(range[0]);
                log.createTime().lt(range[1]);
            });
        }
        return queryable.orderBy(log -> {
            log.createTime().desc();
            log.id().desc();
        }).select(SyncLogListDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncLogDetailDTO detail(Long id) {
        AssertUtils.notNull(id, "记录ID不能为空");
        var dto = db.queryable(SysConfigSyncLogEntity.class)
                .whereById(id)
                .select(SyncLogDetailDTO.class)
                .firstOrNull();
        AssertUtils.notNull(dto, "同步记录不存在");
        return dto;
    }

    /**
     * 写入一条同步记录（审计列显式填充，不走审计拦截器）
     *
     * @param action       动作类型
     * @param payload      结果摘要
     * @param started      开始时间（毫秒时间戳）
     * @param operatorName 发起人（为空时回退到包清单里的发起人）
     * @param targetAccount 本环境认证账号
     * @param manifest     同步包清单，导出与清零为 null
     * @param targetName   目标环境名称
     * @param targetUrl    目标环境地址
     */
    private void write(SyncLogAction action, SyncLogPayload payload, long started, String operatorName,
                       String targetAccount, SyncManifest manifest, String targetName, String targetUrl) {
        var finished = LocalDateTime.now();
        var entity = new SysConfigSyncLogEntity();
        entity.setId(IdUtils.getId());
        entity.setAction(action.name());
        entity.setActionLabel(action.getLabel());
        entity.setOperatorName(clip(operatorName, 64));
        entity.setTargetAccount(clip(targetAccount, 64));
        if (manifest != null) {
            entity.setSourceName(clip(manifest.getSourceName(), 128));
            entity.setSyncTime(manifest.getSyncTime());
            if (StringUtils.isEmpty(entity.getOperatorName())) {
                // 接收端没有登录态：发起人取包清单里记录的测试区操作人
                entity.setOperatorName(clip(manifest.getOperator(), 64));
            }
        }
        entity.setTargetName(clip(targetName, 128));
        entity.setTargetUrl(clip(targetUrl, 512));
        entity.setStartTime(toTime(started));
        entity.setEndTime(finished);
        entity.setCostMs(Math.max(0, System.currentTimeMillis() - started));
        entity.setSuccess(payload.isSuccess());
        entity.setMessage(payload.getMessage());
        entity.setObjectCount(payload.getObjectCount());
        entity.setCreatedCount(payload.getCreatedCount());
        entity.setUpdatedCount(payload.getUpdatedCount());
        entity.setDeletedCount(payload.getDeletedCount());
        entity.setFailedCount(payload.getFailedCount());
        entity.setDetail(payload.getDetail());
        entity.setWarnings(payload.getWarnings());
        entity.setCreateTime(finished);
        entity.setCreateBy(AuthSupport.getLoginId());
        entity.setCreateIp(clientIp());
        var config = Map.of(EasyQueryConfigType.IGNORE_AUDIT, List.of(SysConfigSyncLogEntity.class));
        db.insertable(entity).configure(c -> c.setConfigureArgument(config)).executeRows();
    }

    /**
     * 当前登录账号（接收端无登录态时返回 null）
     *
     * @return 账号
     */
    private String currentOperator() {
        var userInfo = AuthSupport.getUserInfo();
        return userInfo == null ? null : userInfo.getUserName();
    }

    /**
     * 请求来源 IP（取不到不影响记录，留空即可）
     *
     * @return IP，无上下文或解析失败返回 null
     */
    private String clientIp() {
        try {
            var ctx = Context.current();
            return ctx == null ? null : IpUtils.getIp(ctx);
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 毫秒时间戳转本地时间
     *
     * @param millis 毫秒时间戳
     * @return 本地时间
     */
    private static LocalDateTime toTime(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault());
    }

    /**
     * 日期范围归一（yyyy-MM-dd 两元素闭区间）：起始日 00:00 含、结束日次日 00:00 不含
     *
     * @param range 日期范围（起、止）
     * @return 查询边界数组 [起, 止)；参数缺失/不完整/非法时为 null（调用方按不限处理）
     */
    private static LocalDateTime[] dayRange(List<LocalDate> range) {
        if (range == null || range.size() != 2 || range.get(0) == null || range.get(1) == null) {
            return null;
        }
        return new LocalDateTime[]{range.get(0).atStartOfDay(), range.get(1).plusDays(1).atStartOfDay()};
    }

    /**
     * 按列宽截断文本
     *
     * @param text 原文
     * @param max  最大长度
     * @return 截断结果
     */
    private static String clip(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}
