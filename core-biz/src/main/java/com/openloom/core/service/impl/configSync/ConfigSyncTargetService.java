package com.openloom.core.service.impl.configSync;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.proxy.ProxyEntity;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.configSync.*;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.onlineComp.OnlineCompStatus;
import com.openloom.core.domain.onlineComp.SysOnlineCompEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompVersionEntity;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.domain.user.SysUserRoleEntity;
import com.openloom.core.service.auth.IAuthService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.configSync.IConfigSyncTargetService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.validation.annotation.Valid;

import java.util.*;

/**
 * 配置同步接收端实现（正式区侧）。
 * <p>
 * 落库口径为「ID 级镜像」：源 ID 即目标 ID，版本号、对象内部 ID、内容里的引用一律原样写入，
 * 不做任何引用改写。为此必须同时满足：正式区业务配置由 bootstrap 清零、写入通道被冻结拦截、
 * 本服务的落库走冻结旁路。
 * <p>
 * 幂等口径：内容比较排除审计字段（创建人/时间/IP、修改人/时间/IP），同一份内容重复同步判为
 * 「相同跳过」，不产生任何写入，因此不会因 updateTime 变化而反复落库。
 */
@XSlf4j
@Component
@Valid
public class ConfigSyncTargetService implements IConfigSyncTargetService {
    /**
     * 同步令牌绝对有效期（秒）：从认证时刻起一次性窗口，不随调用滑动续期。
     * <p>窗口覆盖「认证 → 预检 → 执行」的完整交互；未走完流程需重新认证。</p>
     */
    private static final int TOKEN_SECONDS = 600;

    /**
     * 令牌校验连续失败告警阈值：同一来源 IP 在计数窗口内失败达到该次数即记 error 级告警
     */
    private static final int TOKEN_FAIL_ALERT_THRESHOLD = 5;

    /**
     * 令牌校验失败计数窗口（秒）
     */
    private static final int TOKEN_FAIL_WINDOW_SECONDS = 600;

    /**
     * 单批写入行数（500~1000 区间）：每批一个独立事务并立即提交，事务时长与整包大小解耦
     */
    private static final int WRITE_BATCH_SIZE = 500;

    /**
     * 编程式事务元数据：取自 {@link #transactionMetaHolder()} 上的 {@code @Transaction} 注解。
     * <p>Solon 的 {@code TranUtils.execute(meta, runnable)} 需要注解实例，
     * 这里在类加载时读一次元数据后复用，避免每批反射。</p>
     */
    private static final Transaction TRAN_META = transactionMeta();
    /**
     * 字典存在性校验的查询参数：跨租户判定（同步请求无租户上下文，不能按当前租户过滤）
     */
    private static final Map<EasyQueryConfigType, Object> IGNORE_COMP_ARGUMENT =
            Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysDictEntity.class));
    /**
     * 在线组件查询参数：组件为全局配置，查询时不按租户过滤
     */
    private static final Map<EasyQueryConfigType, Object> ONLINE_COMP_ARGUMENT =
            Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysOnlineCompEntity.class));
    /**
     * 在线组件版本查询参数：版本行随组件全局存储，查询时不按租户过滤
     */
    private static final Map<EasyQueryConfigType, Object> ONLINE_COMP_VERSION_ARGUMENT =
            Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysOnlineCompVersionEntity.class));
    /**
     * 初始化清零的输入型确认文案（须由操作者照抄，防止误触）
     */
    public static final String BOOTSTRAP_CONFIRM_TEXT = "清空正式区业务配置";

    @Inject
    private EasyEntityQuery db;
    @Inject
    private ConfigSyncRowMapper rowMapper;
    @Inject
    private ConfigSyncDigest digest;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IAuthService authService;
    @Inject
    private IFileService fileService;
    @Inject
    private IBizDesignService bizDesignService;

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncAuthResult auth(SyncAuthDTO dto) {
        assertFrozenForSync();
        if (dto == null) {
            throw new ArgumentException("认证请求体不能为空");
        }
        var admin = authService.verifySuperAdminCredentials(dto.getAccount(), dto.getPassword(), dto.getTotpCode());
        var token = StringUtils.randomString(32);
        //令牌与首个调用来源绑定（IP + UA 哈希）：令牌泄漏到其他网络位置也无法使用
        var operator = SyncOperator.of(admin.getId(), admin.getAccount());
        operator.setClientIp(currentClientIp());
        operator.setClientUaHash(currentClientUaHash());
        operator.setExpireAt(System.currentTimeMillis() + TOKEN_SECONDS * 1000L);
        cacheService.store(CacheKey.CONFIG_SYNC_TOKEN + token, operator, TOKEN_SECONDS);
        log.info("[配置同步] 正式区已签发同步令牌，账号={}，来源IP={}，有效期={}秒（一次性，不滑动续期）",
                admin.getAccount(), operator.getClientIp(), TOKEN_SECONDS);
        var result = new SyncAuthResult();
        result.setToken(token);
        result.setExpireSeconds(TOKEN_SECONDS);
        result.setAccount(admin.getAccount());
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncOperator checkToken(String token) {
        if (StringUtils.isEmpty(token)) {
            throw new NotAllowedException("同步令牌不能为空，请先完成正式区凭据认证");
        }
        var key = CacheKey.CONFIG_SYNC_TOKEN + token;
        var operator = cacheService.get(key, SyncOperator.class);
        if (operator == null || StringUtils.isEmpty(operator.getAccount())) {
            recordTokenFailure("令牌不存在或已过期");
            throw new NotAllowedException("同步令牌无效或已过期，请重新认证");
        }
        //绝对有效期：过期即失效，不再按命中次数续期（旧实现靠 delay 续命，只要每 200 秒调用一次就能无限使用）
        if (operator.getExpireAt() != null && System.currentTimeMillis() > operator.getExpireAt()) {
            cacheService.remove(key);
            recordTokenFailure("令牌已超过绝对有效期");
            throw new NotAllowedException("同步令牌已过期，请重新认证");
        }
        //来源绑定：签发时记录的 IP 与 UA 哈希必须与当前请求一致，否则令牌视为泄漏并立即作废
        var currentIp = currentClientIp();
        var currentUa = currentClientUaHash();
        if (!sameOrigin(operator.getClientIp(), currentIp) || !sameOrigin(operator.getClientUaHash(), currentUa)) {
            cacheService.remove(key);
            log.error("[配置同步] 同步令牌来源不一致已作废，账号={}，签发IP={}，当前IP={}",
                    operator.getAccount(), operator.getClientIp(), currentIp);
            recordTokenFailure("令牌来源不一致");
            throw new NotAllowedException("同步令牌与签发来源不一致，已失效，请重新认证");
        }
        //一次性轮换：旧令牌立即删除，签发新令牌供下一次调用使用；有效期沿用原绝对到期时间，不延长窗口
        cacheService.remove(key);
        var rotated = StringUtils.randomString(32);
        var next = operator.copyBinding();
        cacheService.store(CacheKey.CONFIG_SYNC_TOKEN + rotated, next, remainingTokenSeconds(next));
        //返回给调用方的副本带轮换令牌（不写缓存，故旧令牌无法再用）
        operator.setToken(rotated);
        return operator;
    }

    /**
     * 当前请求来源 IP（无请求上下文时返回 null，令牌校验会因绑定不一致而拒绝）
     *
     * @return 来源 IP
     */
    private String currentClientIp() {
        var ctx = ContextUtils.getContext();
        return ctx == null ? null : IpUtils.getIp(ctx);
    }

    /**
     * 当前请求 UA 哈希（仅摘要，不留原文）
     *
     * @return UA 的 MD5，无 UA 时返回空串
     */
    private String currentClientUaHash() {
        var ctx = ContextUtils.getContext();
        var ua = ctx == null ? null : ctx.header("User-Agent");
        return StringUtils.isEmpty(ua) ? "" : HashUtils.md5(ua);
    }

    /**
     * 来源比对：签发出值为空（历史令牌）时不作为放行依据，一律按不一致处理
     *
     * @param expected 签发时的绑定值
     * @param actual   当前请求值
     * @return true=一致
     */
    private static boolean sameOrigin(String expected, String actual) {
        return expected != null && expected.equals(actual);
    }

    /**
     * 计算轮换令牌的剩余有效期（秒）：绝对到期时间不变，至少 1 秒
     *
     * @param operator 操作者
     * @return 剩余秒数
     */
    private static int remainingTokenSeconds(SyncOperator operator) {
        if (operator.getExpireAt() == null) {
            return TOKEN_SECONDS;
        }
        var remaining = (operator.getExpireAt() - System.currentTimeMillis()) / 1000L;
        return (int) Math.max(1, remaining);
    }

    /**
     * 记录令牌校验失败：按来源 IP 计数，达到阈值记 error 级告警
     *
     * @param reason 失败原因
     */
    private void recordTokenFailure(String reason) {
        var ip = currentClientIp();
        var key = CacheKey.CONFIG_SYNC_TOKEN_FAIL + (ip == null ? "unknown" : ip);
        try {
            //原子自增：并发失败不丢计数
            var count = cacheService.increment(key, 1, TOKEN_FAIL_WINDOW_SECONDS);
            if (count >= TOKEN_FAIL_ALERT_THRESHOLD) {
                log.error("[配置同步] 同步令牌校验连续失败告警：来源IP={}，窗口内失败{}次，最近原因={}",
                        ip, count, reason);
            } else {
                log.warn("[配置同步] 同步令牌校验失败：来源IP={}，原因={}，窗口内累计{}次", ip, reason, count);
            }
        } catch (Exception e) {
            log.warn("[配置同步] 令牌失败计数写入异常（不影响拒绝结果）", e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncPreviewResult preview(SyncPackage pkg) {
        assertFrozenForSync();
        return doPreview(pkg);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncInventoryResult inventory(SyncInventoryQuery query) {
        assertFrozenForSync();
        var requested = new LinkedHashMap<SyncObjectKind, Set<Long>>();
        if (query != null && query.getItems() != null) {
            for (var ref : query.getItems()) {
                if (ref == null || ref.getKind() == null || ref.getId() == null || !ref.getKind().isSelectable()) {
                    continue;
                }
                requested.computeIfAbsent(ref.getKind(), _ -> new LinkedHashSet<>()).add(ref.getId());
            }
        }
        //必须提交 items 白名单：省略 items 就返回全量摘要，等于把目标环境对象拓扑（含 digest 指纹）
        //一次性交出去，可被用于测绘或精确构造同步包
        if (requested.isEmpty()) {
            throw new ArgumentException("现状摘要必须提交 items 白名单，不允许省略 items 拉取全量");
        }
        var result = new SyncInventoryResult();
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isSelectable()) {
                continue;
            }
            var sourceIds = requested.get(kind);
            if (sourceIds == null || sourceIds.isEmpty()) {
                continue;
            }
            //按白名单主键取目标行，避免整表加载（原实现每个对象类型都 loadAllRows 全表 + 版本表 + 子表）
            var mainRows = new LinkedHashMap<>(loadRowsOf(kind.getEntityClass(), sourceIds));
            var versionByForeignKey = kind.hasVersions()
                    ? groupByForeignKey(loadAllRows(kind.getVersionEntityClass()), kind.getVersionForeignKey())
                    : Map.<Long, List<Map<String, Object>>>of();
            var childKind = childKindOf(kind);
            var childrenByOwner = childKind == null
                    ? Map.<Long, List<Map<String, Object>>>of()
                    : groupByForeignKey(loadAllRows(childKind.getEntityClass()), childKind.getOwnerForeignKey());
            for (var id : sourceIds) {
                var row = mainRows.get(id);
                if (row == null) {
                    //目标不存在该对象（新增候选），由调用方按 NEW 处理，无需在这里补条目
                    continue;
                }
                var versions = versionByForeignKey.getOrDefault(id, List.of());
                var children = childrenByOwner.getOrDefault(id, List.of());
                var item = new SyncInventoryItem();
                item.setKind(kind);
                item.setId(id);
                item.setBusinessKey(rowMapper.businessKey(kind, row));
                //不再返回 displayName 等业务内容，只给 digest 指纹用于差异判定
                item.setDigest(digest.objectDigest(kind, row, versions, children));
                for (var versionRow : versions) {
                    var version = versionRow.get("version");
                    if (version instanceof Number number) {
                        item.getVersions().add(SyncInventoryVersion.of(number.intValue(),
                                digest.versionDigest(versionRow)));
                    }
                }
                result.getItems().add(item);
            }
            //镜像删除候选：目标该类型存在、但不在白名单内的对象（白名单即源侧全量清单）
            for (var extraRow : loadAllRows(kind.getEntityClass())) {
                var id = rowMapper.longValue(extraRow, "id");
                if (id == null || sourceIds.contains(id)) {
                    continue;
                }
                result.getExtras().add(SyncExtraObject.of(kind, id, rowMapper.businessKey(kind, extraRow)));
            }
        }
        return result;
    }

    /**
     * {@inheritDoc}
     * <p>落库不再是单事务：镜像删除按对象类型、行写入按 500 行一批各自提交（见 {@link #inBatchTran}），
     * 避免十几万行配置在一个事务里跑数分钟、长时间持有行锁与 undo。
     * 每一批都以主键做幂等 upsert，因此中途失败后重新执行同一份包即可从断点续传；
     * 代价是失败时已提交的批次不会回滚（配置以「按批推进」为准，而不是整包原子）。</p>
     */
    @Override
    @Lock(value = LockKey.CONFIG_SYNC_APPLY, name = "配置同步")
    public SyncApplyResult apply(SyncPackage pkg) {
        assertFrozenForSync();
        var result = new SyncApplyResult();
        result.setManifest(pkg == null ? null : pkg.getManifest());
        var preview = doPreview(pkg);
        result.setItems(preview.getItems());
        result.setWarnings(preview.getWarnings());
        if (!preview.isOk()) {
            result.setSuccess(false);
            result.setMessage("预检未通过，本次同步已取消");
            return result;
        }
        var started = System.currentTimeMillis();
        var inventory = inventoryOf(pkg);
        ConfigFreezeGuard.runInSync(() -> {
            //落库前再校验一次字典编码唯一：预检到写入之间，正式区可能已被并发写入占用同一编码
            var dictProblems = dictCodeProblems(pkg);
            if (!dictProblems.isEmpty()) {
                throw new BusinessException(String.join("；", dictProblems));
            }
            //在线组件可用性同理：预检到写入之间组件可能在正式区被占用或被修改
            var onlineProblems = onlineCompChecks(pkg).errors();
            if (!onlineProblems.isEmpty()) {
                throw new BusinessException(String.join("；", onlineProblems));
            }
            //工作流组织引用同理：预检到写入之间正式区可能删除了引用的角色/岗位/部门/人员
            var orgProblems = checkOrgRefs(pkg).errors();
            if (!orgProblems.isEmpty()) {
                throw new BusinessException(String.join("；", orgProblems));
            }
            //逆序先做镜像删除（先子后父），再按正序落库包内对象；每类对象一个短事务
            var kinds = SyncObjectKind.values();
            for (var i = kinds.length - 1; i >= 0; i--) {
                var kind = kinds[i];
                if (!kind.isSelectable()) {
                    continue;
                }
                inBatchTran("镜像删除-" + kind.getLabel(), () -> {
                    deleteExtraVersions(kind, inventory);
                    deleteExtraRows(kind, inventory);
                });
            }
            //字段行对齐：本次同步的模型先删目标多余行，再随包内行 upsert
            for (var kind : kinds) {
                if (!kind.isOwned()) {
                    continue;
                }
                var childBundle = bundleOf(pkg, kind);
                if (childBundle != null) {
                    inBatchTran("字段行对齐-" + kind.getLabel(), () -> deleteExtraChildren(kind, childBundle));
                }
            }
            for (var kind : kinds) {
                var bundle = bundleOf(pkg, kind);
                if (bundle == null) {
                    continue;
                }
                applyRowsBatched(kind.getLabel(), kind.getEntityClass(), rowsOf(bundle));
                if (kind.hasVersions()) {
                    applyRowsBatched(kind.getLabel() + "-版本", kind.getVersionEntityClass(), rowsOfVersion(bundle));
                }
            }
        });
        var created = preview.getItems().stream()
                .filter(item -> item.getStatus() == SyncPreviewStatus.CREATE).count();
        var updated = preview.getItems().stream()
                .filter(item -> item.getStatus() == SyncPreviewStatus.UPDATE).count();
        var skipped = preview.getItems().stream()
                .filter(item -> item.getStatus() == SyncPreviewStatus.SAME).count();
        var deleted = preview.getItems().stream()
                .filter(item -> item.getStatus() == SyncPreviewStatus.DELETE).count();
        result.setSuccess(true);
        result.setMessage("同步完成：新增 " + created + " 行，更新 " + updated + " 行，删除 " + deleted
                + " 行，相同跳过 " + skipped + " 行");
        var scope = new LinkedHashMap<String, Long>();
        for (var item : preview.getItems()) {
            scope.merge(item.getKindLabel() == null ? "-" : item.getKindLabel(), 1L, Long::sum);
        }
        //物理表同步放到配置事务提交之后：MySQL/Oracle 等库的 DDL 会隐式提交当前事务，
        //若放在事务内，整包配置会在第一次建表/补列时就已提交，之后任何模型失败都无法回滚
        //DDL 失败只记入结果：配置已提交，表结构同步可重复执行，修正后重新同步即可
        afterCommit(() -> ConfigFreezeGuard.runInSync(() -> syncModelTables(pkg, result)));
        log.info("[配置同步] 正式区执行完成，来源={}，操作者={}，对象清单={}，新增={}，更新={}，删除={}，跳过={}，耗时={}ms",
                sourceName(pkg), operator(pkg), scope, created, updated, deleted, skipped,
                System.currentTimeMillis() - started);
        afterCommit(this::evictConfigCaches);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncStatusResult status() {
        var result = new SyncStatusResult();
        result.setFrozen(ConfigFreezeGuard.isFrozen());
        result.setConfirmText(BOOTSTRAP_CONFIRM_TEXT);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transaction
    @Lock(value = LockKey.CONFIG_SYNC_APPLY, name = "配置同步")
    public SyncBootstrapResult bootstrap(SyncBootstrapDTO dto) {
        if (!ConfigFreezeGuard.isFrozen()) {
            throw new NotAllowedException("当前部署未开启配置冻结，初始化清零只在正式区可用");
        }
        var confirmText = dto.getConfirmText() == null ? "" : dto.getConfirmText().trim();
        AssertUtils.isTrue(BOOTSTRAP_CONFIRM_TEXT.equals(confirmText),
                "确认文案不正确，请输入：" + BOOTSTRAP_CONFIRM_TEXT);
        var admin = authService.verifyCurrentAdminTotp(dto.getTotpCode());
        var result = new SyncBootstrapResult();
        var kinds = SyncObjectKind.values();
        //逆序清空：后声明的对象依赖先声明的对象，先清子再清父
        for (var i = kinds.length - 1; i >= 0; i--) {
            var kind = kinds[i];
            if (kind.hasVersions()) {
                var versionTable = kind.getVersionTableName();
                result.addItem(SyncBootstrapItem.of(kind, true, versionTable, clearTable(versionTable)));
            }
            var table = kind.getTableName();
            result.addItem(SyncBootstrapItem.of(kind, false, table, clearTable(table)));
        }
        result.setMessage("初始化清零完成：共清空 " + result.getItems().size() + " 张表、"
                + result.getTotalRows() + " 行，下一步请在测试区执行全量同步");
        log.warn("[配置同步] 正式区初始化清零完成，操作者={}，表数={}，总行数={}",
                admin.getAccount(), result.getItems().size(), result.getTotalRows());
        afterCommit(this::evictConfigCaches);
        return result;
    }

    /**
     * 清理同步对象相关的全部缓存标签：同步落库不经设计侧 Service，不会触发其 {@code @CacheRemove}。
     * <p>
     * 多清几个标签的代价只是下一次重新读库，漏清则正式区会继续用旧配置运行。
     */
    private void evictConfigCaches() {
        var tags = String.join(",",
                CacheKey.DICT_TAG,
                CacheKey.DICT_ITEM_TAG,
                CacheKey.BIZ_MODEL_TAG,
                CacheKey.BIZ_MODEL_LIST_TAG,
                CacheKey.BIZ_MODEL_FIELD_LIST_TAG,
                CacheKey.BUSINESS_TAG,
                CacheKey.BIZ_VIEW_TAG,
                CacheKey.BIZ_SCHEMA_TAG,
                CacheKey.BIZ_SCRIPT_TAG,
                CacheKey.BIZ_WORKFLOW_TAG,
                CacheKey.DYNAMIC_PAGE_TAG,
                CacheKey.DY_API_TAG,
                CacheKey.MCP_SERVER_TAG,
                CacheKey.MCP_TOOL_TAG,
                CacheKey.QUERY_PLAN_TAG,
                CacheKey.QUERY_SCRIPT_TAG,
                CacheKey.ONLINE_COMP_TAG);
        OpenloomCacheExecutor.remove(cacheService, null, tags);
    }

    /**
     * 在事务提交后执行（回滚不触发；不在事务中则立即执行），异常只记日志
     *
     * @param action 提交后执行的动作
     */
    private void afterCommit(Runnable action) {
        if (TranUtils.inTrans()) {
            TranUtils.listen(new TranListener() {
                @Override
                public void afterCommit() {
                    runQuietly(action);
                }
            });
        } else {
            runQuietly(action);
        }
    }

    /**
     * 静默执行动作：失败只记日志，不影响已完成的主流程
     *
     * @param action 动作
     */
    private void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (Throwable e) {
            log.error("[配置同步] 提交后动作执行失败", e);
        }
    }

    /**
     * 读取分批事务所需的注解元数据（只读本类方法上的 {@code @Transaction}）
     *
     * @return 事务注解实例
     */
    private static Transaction transactionMeta() {
        try {
            var meta = ConfigSyncTargetService.class.getDeclaredMethod("transactionMetaHolder")
                    .getAnnotation(Transaction.class);
            if (meta == null) {
                throw new IllegalStateException("配置同步分批事务注解缺失");
            }
            return meta;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("配置同步分批事务元数据缺失", e);
        }
    }

    /**
     * 事务注解载体：仅用于承载 {@code @Transaction} 元数据，供 {@link #inBatchTran} 复用，不参与业务调用
     */
    @Transaction
    private void transactionMetaHolder() {
    }

    /**
     * 在独立事务中执行一批写操作并立即提交。
     * <p>调用前不得处于外层事务中（apply/importApply 已移除 {@code @Transaction}），
     * 否则 {@code required} 策略会并入外层事务，分批提交就失去意义。</p>
     *
     * @param batchLabel 批次标签（日志定位用）
     * @param action     写操作
     */
    private void inBatchTran(String batchLabel, Runnable action) {
        try {
            TranUtils.execute(TRAN_META, action::run);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new BusinessException("配置同步批次[" + batchLabel + "]落库失败：" + e.getMessage());
        }
    }

    /**
     * 物理清空一张表（含已逻辑删除行：清零后这些表只接收同步数据，不留残余行）
     *
     * @param table 物理表名（取自实体 {@code @Table} 注解，非外部输入）
     * @return 清零行数
     */
    private long clearTable(String table) {
        //标识符随方言加引用：Oracle/达梦把未加引号的标识符转大写，与平台建表的小写物理名失配
        return db.sqlExecute(deleteAllSql(DynamicTableFacade.currentDialect(), table), new ArrayList<>());
    }

    /**
     * 删除镜像多余版本行：目标存在、父对象仍在源侧清单、但版本号已从测试区删除
     *
     * @param kind      对象类型
     * @param inventory 源侧全量清单索引
     */
    private void deleteExtraVersions(SyncObjectKind kind, Map<SyncObjectKind, Map<Long, Set<Integer>>> inventory) {
        if (!kind.hasVersions()) {
            return;
        }
        var sourceVersions = inventory.getOrDefault(kind, Map.of());
        var ids = new ArrayList<Long>();
        for (var row : loadAllRows(kind.getVersionEntityClass())) {
            var foreignId = rowMapper.longValue(row, kind.getVersionForeignKey());
            var id = rowMapper.longValue(row, "id");
            var versionValue = row.get("version");
            var version = versionValue instanceof Number number ? number.intValue() : null;
            if (id == null || foreignId == null || version == null) {
                continue;
            }
            var allowed = sourceVersions.get(foreignId);
            if (allowed != null && !allowed.contains(version)) {
                ids.add(id);
            }
        }
        deleteByIds(kind.getVersionTableName(), ids);
    }

    /**
     * 删除镜像多余主对象：目标存在而源侧全量清单不存在，连带其版本行与从属行
     *
     * @param kind      对象类型
     * @param inventory 源侧全量清单索引
     */
    private void deleteExtraRows(SyncObjectKind kind, Map<SyncObjectKind, Map<Long, Set<Integer>>> inventory) {
        var sourceIds = inventory.getOrDefault(kind, Map.of());
        var ids = new ArrayList<Long>();
        for (var row : loadAllRows(kind.getEntityClass())) {
            var id = rowMapper.longValue(row, "id");
            if (id != null && !sourceIds.containsKey(id)) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        deleteByIds(kind.getTableName(), ids);
        if (kind.hasVersions()) {
            deleteByColumn(kind.getVersionTableName(), kind.getVersionForeignKey(), ids);
        }
        var childKind = childKindOf(kind);
        if (childKind != null) {
            deleteByColumn(childKind.getTableName(), childKind.getOwnerForeignKey(), ids);
        }
    }

    /**
     * 字段行对齐：删除本次同步模型下、包内不存在的字段行
     *
     * @param kind   从属对象类型
     * @param bundle 从属数据块（ownerIds 为本次同步的模型）
     */
    private void deleteExtraChildren(SyncObjectKind kind, SyncObjectBundle bundle) {
        var ownerIds = bundle.getOwnerIds();
        if (ownerIds == null || ownerIds.isEmpty()) {
            return;
        }
        var keepKeys = new LinkedHashSet<String>();
        for (var row : rowsOf(bundle)) {
            keepKeys.add(rowMapper.businessKey(kind, row));
        }
        var ids = new ArrayList<Long>();
        for (var row : loadAllRows(kind.getEntityClass())) {
            var ownerId = rowMapper.longValue(row, kind.getOwnerForeignKey());
            if (ownerId == null || !ownerIds.contains(ownerId)) {
                continue;
            }
            if (keepKeys.contains(rowMapper.businessKey(kind, row))) {
                continue;
            }
            var id = rowMapper.longValue(row, "id");
            if (id != null) {
                ids.add(id);
            }
        }
        deleteByIds(kind.getTableName(), ids);
    }

    /**
     * 按本次同步的模型补齐物理表结构（新增列/建表/视图重建）：不调则正式区动态表缺列
     * <p>
     * 必须在配置事务提交之后执行：MySQL/Oracle 等库的 DDL 会隐式提交当前事务，放在事务内会把整包配置
     * 在第一次建表/补列时就提前提交，后续模型失败时已写入的配置无法回滚。
     * <p>
     * 系统平台表模型（{@code sysTable=true}，即导入自 sys_ 前缀物理表）跳过：这类表结构由平台代码维护，
     * 平台既有入口 {@code syncDataModelTable} 对其只读，且只允许「从表结构刷新配置」这一数据库→配置方向。
     * 正式区同版本代码下该表结构本就一致，包内的模型行与字段行照常落库即可。
     * <p>
     * 单个模型失败只记入结果、不撤销已提交的配置：表结构同步可重复执行，修正后重新同步即可。
     *
     * @param pkg    同步包
     * @param result 执行结果（追加物理表同步失败说明）
     */
    private void syncModelTables(SyncPackage pkg, SyncApplyResult result) {
        try {
            var bundle = bundleOf(pkg, SyncObjectKind.DATA_MODEL);
            if (bundle == null) {
                return;
            }
            //物理表同步走平台既有入口，内部按当前租户查模型与业务：接收端无登录态，
            //故按模型自身所属租户临时建立上下文，避免因缺租户上下文直接失败；
            //全部模型都是系统平台表时无需触碰租户上下文，故首次真正同步时才取原值
            Long originCompId = null;
            var contextPrepared = false;
            var failures = new ArrayList<String>();
            for (var row : rowsOf(bundle)) {
                var modelId = rowMapper.longValue(row, "id");
                if (modelId == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(rowMapper.value(row, "sysTable"))) {
                    continue;
                }
                if (!contextPrepared) {
                    originCompId = AuthSupport.getCompId();
                    contextPrepared = true;
                }
                try {
                    AuthSupport.setCompId(rowMapper.longValue(row, "compId"));
                    bizDesignService.syncDataModelTable(modelId);
                } catch (Exception e) {
                    log.error("[配置同步] 数据模型物理表同步失败，modelId={}", modelId, e);
                    var code = textValue(row, "code");
                    failures.add((StringUtils.isEmpty(code) ? String.valueOf(modelId) : code) + "：" + e.getMessage());
                } finally {
                    AuthSupport.setCompId(originCompId);
                }
            }
            if (failures.isEmpty()) {
                return;
            }
            result.setSuccess(false);
            result.setMessage(result.getMessage() + "；物理表同步失败 " + failures.size() + " 项："
                    + String.join("；", failures) + "（配置已写入，修正后可重新同步）");
            result.getWarnings().addAll(failures);
        } catch (Exception e) {
            //兜底：取包、遍历行等循环外异常到不了 warnings，必须在此落结果，避免配置已提交而页面毫无提示
            log.error("[配置同步] 物理表同步未完成", e);
            result.setSuccess(false);
            result.setMessage(result.getMessage() + "；物理表同步未完成：" + e.getMessage() + "（配置已写入，修正后可重新同步）");
            result.getWarnings().add("物理表同步未完成：" + e.getMessage());
        }
    }

    /**
     * 批量删除的批次大小（与平台批量口径一致）
     */
    private static final int DELETE_BATCH_SIZE = 500;

    /**
     * 按主键物理删除（不留逻辑删除残行，与清零口径一致）
     *
     * @param table 物理表名（取自实体 {@code @Table} 注解）
     * @param ids   主键列表
     */
    private void deleteByIds(String table, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        //标识符随方言加引用：Oracle/达梦把未加引号的标识符转大写，与平台建表的小写物理名失配
        var dialect = DynamicTableFacade.currentDialect();
        for (var batch : ListUtils.splitList(ids, DELETE_BATCH_SIZE)) {
            db.sqlExecute(deleteInSql(dialect, table, "id", batch.size()), new ArrayList<>(batch));
        }
    }

    /**
     * 按外键物理删除（父对象被镜像删除时清理其版本行与从属行）
     *
     * @param table  物理表名
     * @param column 外键属性名（转换为物理列名）
     * @param values 外键值列表
     */
    private void deleteByColumn(String table, String column, List<Long> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        var physicalColumn = DynamicTableFacade.columnName(column);
        var dialect = DynamicTableFacade.currentDialect();
        for (var batch : ListUtils.splitList(values, DELETE_BATCH_SIZE)) {
            db.sqlExecute(deleteInSql(dialect, table, physicalColumn, batch.size()), new ArrayList<>(batch));
        }
    }

    /**
     * 物理清空语句（标识符按方言引用）
     *
     * @param dialect 数据库方言
     * @param table   物理表名
     * @return 清空语句
     */
    static String deleteAllSql(DynamicDatabase dialect, String table) {
        return "DELETE FROM " + dialect.quote(table);
    }

    /**
     * 按列批量删除语句（列与表按方言引用，值以 ? 占位）
     *
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param column  物理列名
     * @param count   占位符个数
     * @return 删除语句
     */
    static String deleteInSql(DynamicDatabase dialect, String table, String column, int count) {
        var placeholders = String.join(",", Collections.nCopies(count, "?"));
        return "DELETE FROM " + dialect.quote(table) + " WHERE " + dialect.quote(column) + " IN (" + placeholders + ")";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Long uploadImportPackage(byte[] content) {
        AssertUtils.isTrue(content != null && content.length > 0, "同步包文件不能为空");
        return fileService.save(content, SyncPackageCodec.fileName("import"), null);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncPreviewResult importPreview(SyncImportDTO dto) {
        return preview(readPackageFile(dto));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Lock(value = LockKey.CONFIG_SYNC_APPLY, name = "配置同步")
    public SyncApplyResult importApply(SyncImportDTO dto) {
        authService.verifyCurrentAdminTotp(dto.getTotpCode());
        return apply(readPackageFile(dto));
    }

    /**
     * 读取离线包文件并解析（只接受本功能导出的文件，避免把任意托管文件当同步包读入）
     *
     * @param dto 包文件入参
     * @return 同步包
     */
    private SyncPackage readPackageFile(SyncImportDTO dto) {
        AssertUtils.notNull(dto.getFileId(), "请先上传同步包文件");
        var name = fileService.getName(dto.getFileId());
        if (StringUtils.isEmpty(name) || !name.startsWith(SyncPackageCodec.FILE_PREFIX)) {
            throw new ArgumentException("该文件不是配置同步离线包");
        }
        return SyncPackageCodec.read(fileService.readBytes(dto.getFileId()));
    }

    /**
     * 整包预检：逐行判定目标状态，并校验字典存在性
     *
     * @param pkg 同步包
     * @return 逐行结论
     */
    private SyncPreviewResult doPreview(SyncPackage pkg) {
        var result = new SyncPreviewResult();
        if (pkg == null || pkg.getBundles() == null || pkg.getBundles().isEmpty()) {
            result.addError("同步包为空");
            return result;
        }
        //缺清单的包（旧版本导出、字段缺失）反序列化后是空集合而非 null：
        //按空清单做镜像判定会把正式区全部对象列为多余并清空，因此包内有对象却无清单时必须拒绝
        if (pkg.getSourceInventory() == null || pkg.getSourceInventory().isEmpty()) {
            result.addError("同步包缺少源侧清单，请在测试区重新生成");
            return result;
        }
        var includedIds = collectRowIds(pkg);
        //依赖校验：源侧闭包把命中的引用全部纳入包内，出现包外引用说明包结构与源侧不一致，直接阻断
        if (pkg.getConfigRefIds() != null) {
            for (var refId : pkg.getConfigRefIds()) {
                if (refId != null && !includedIds.contains(refId)) {
                    result.addError("同步包缺少被引用的配置[" + refId + "]，请在测试区重新生成同步包");
                }
            }
        }
        //字典编码唯一：同步落库绕过 DictService 的后端校验，必须在此补上同口径判定
        for (var problem : dictCodeProblems(pkg)) {
            result.addError(problem);
        }
        //在线组件可用性：草稿、未发布、停用被引用、编码重复与目标编码冲突
        var onlineChecks = onlineCompChecks(pkg);
        onlineChecks.errors().forEach(result::addError);
        result.getWarnings().addAll(onlineChecks.warnings());
        var dictIdCache = new HashMap<Long, Boolean>();
        var dictCodeCache = new HashMap<String, Boolean>();
        //包内字典直接视为存在：本次同步会把它一并写入正式区，无需目标侧已有
        for (var row : dictRowsOf(pkg)) {
            var dictId = rowMapper.longValue(row, "id");
            if (dictId != null) {
                dictIdCache.put(dictId, true);
            }
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code)) {
                dictCodeCache.put(code, true);
            }
        }
        var inventory = inventoryOf(pkg);
        //包内版本行与从属行按父 ID 分组：主行用对象整体摘要（主行 + 版本集合 + 从属集合）判定
        var pkgVersions = new LinkedHashMap<SyncObjectKind, Map<Long, List<Map<String, Object>>>>();
        var pkgChildren = new LinkedHashMap<SyncObjectKind, Map<Long, List<Map<String, Object>>>>();
        for (var kind : SyncObjectKind.values()) {
            var bundle = bundleOf(pkg, kind);
            if (bundle == null) {
                continue;
            }
            if (kind.isOwned()) {
                pkgChildren.put(kind, groupByForeignKey(rowsOf(bundle), kind.getOwnerForeignKey()));
            } else if (kind.hasVersions()) {
                pkgVersions.put(kind, groupByForeignKey(rowsOfVersion(bundle), kind.getVersionForeignKey()));
            }
        }
        //包内行：逐行判定目标状态
        for (var kind : SyncObjectKind.values()) {
            var bundle = bundleOf(pkg, kind);
            if (bundle == null) {
                continue;
            }
            if (kind.isOwned()) {
                previewPlainRows(result, kind, kind.getEntityClass(), rowsOf(bundle), dictIdCache, dictCodeCache);
                continue;
            }
            previewMainRows(result, kind, rowsOf(bundle), pkgVersions.get(kind),
                    pkgChildren.get(childKindOf(kind)), dictIdCache, dictCodeCache);
            if (kind.hasVersions()) {
                previewPlainRows(result, kind, kind.getVersionEntityClass(), rowsOfVersion(bundle),
                        dictIdCache, dictCodeCache);
            }
        }
        //镜像删除预检：以源侧全量清单为准（与本次勾选无关），逐项列出将被删除的对象与版本行
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isSelectable()) {
                continue;
            }
            previewExtraObjects(result, kind, inventory);
            if (kind.hasVersions()) {
                previewExtraVersions(result, kind, inventory);
            }
        }
        //字段行对齐：本次同步的模型下，目标存在而包内不存在的字段行将被删除
        for (var kind : SyncObjectKind.values()) {
            if (!kind.isOwned()) {
                continue;
            }
            var childBundle = bundleOf(pkg, kind);
            if (childBundle != null) {
                previewExtraChildren(result, kind, childBundle);
            }
        }
        //钉版本引用完整性：工作流等钉住的视图版本必须在包内存在，否则正式区运行时会读不到版本内容
        checkPinnedRefs(result, pkg);
        //页面/视图引用的在线组件缺失提示（不阻断：正式区可能已有同编码可用组件）
        checkOnlineCompRefs(result, pkg);
        //工作流引用的组织数据（角色/岗位/部门编码、人员账号）必须在正式区可解析，按引用用途区分阻断与提示
        var orgChecks = checkOrgRefs(pkg);
        orgChecks.errors().forEach(result::addError);
        result.getWarnings().addAll(orgChecks.warnings());
        return result;
    }

    /**
     * 预检主表行：对象摘要（主行 + 版本集合 + 从属集合）一致判为相同，否则覆盖更新
     *
     * @param result        预检结果累加器
     * @param kind          对象类型
     * @param rows          包内主表行
     * @param pkgVersions   包内版本行（父 ID 分组）
     * @param pkgChildren   包内从属行（父 ID 分组）
     * @param dictIdCache   字典 ID 存在性缓存
     * @param dictCodeCache 字典编码存在性缓存
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void previewMainRows(SyncPreviewResult result, SyncObjectKind kind, List<Map<String, Object>> rows,
                                 Map<Long, List<Map<String, Object>>> pkgVersions,
                                 Map<Long, List<Map<String, Object>>> pkgChildren,
                                 Map<Long, Boolean> dictIdCache, Map<String, Boolean> dictCodeCache) {
        if (rows.isEmpty()) {
            return;
        }
        var ids = rowIdsOf(result, kind, rows);
        Map<Long, Map<String, Object>> existing = loadRows((Class) kind.getEntityClass(), ids);
        var targetVersions = kind.hasVersions()
                ? groupByForeignKey(loadAllRows(kind.getVersionEntityClass()), kind.getVersionForeignKey())
                : Map.<Long, List<Map<String, Object>>>of();
        var childKind = childKindOf(kind);
        var targetChildren = childKind == null
                ? Map.<Long, List<Map<String, Object>>>of()
                : groupByForeignKey(loadAllRows(childKind.getEntityClass()), childKind.getOwnerForeignKey());
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id == null) {
                continue;
            }
            var businessKey = rowMapper.businessKey(kind, row);
            var dictProblems = missingDicts(row, dictIdCache, dictCodeCache);
            if (!dictProblems.isEmpty()) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.MISSING_DICT, String.join("；", dictProblems)));
                continue;
            }
            var target = existing.get(id);
            if (target == null) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.CREATE, null));
                continue;
            }
            var targetKey = rowMapper.businessKey(kind, target);
            if (!Objects.equals(businessKey, targetKey)) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.CONFLICT, "正式区已存在同 ID 的其他配置（" + targetKey + "），请先清理后重试"));
                continue;
            }
            var same = Objects.equals(
                    digest.objectDigest(kind, row, groupRows(pkgVersions, id), groupRows(pkgChildren, id)),
                    digest.objectDigest(kind, target, groupRows(targetVersions, id), groupRows(targetChildren, id)));
            result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                    same ? SyncPreviewStatus.SAME : SyncPreviewStatus.UPDATE, null));
        }
    }

    /**
     * 预检行级状态（版本行与从属行）：同 ID 同业务键且内容摘要一致即判为相同
     *
     * @param result        预检结果累加器
     * @param kind          对象类型
     * @param entityClass   该批行所属表的实体类型（主表或版本表）
     * @param rows          行快照列表
     * @param dictIdCache   字典 ID 存在性缓存
     * @param dictCodeCache 字典编码存在性缓存
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void previewPlainRows(SyncPreviewResult result, SyncObjectKind kind, Class<?> entityClass,
                                  List<Map<String, Object>> rows,
                                  Map<Long, Boolean> dictIdCache, Map<String, Boolean> dictCodeCache) {
        if (rows.isEmpty()) {
            return;
        }
        var ids = new ArrayList<Long>();
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id == null) {
                result.addError(kind.getLabel() + "存在缺少主键的行，同步包已损坏");
            } else {
                ids.add(id);
            }
        }
        Map<Long, Map<String, Object>> existing = loadRows((Class) entityClass, ids);
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id == null) {
                continue;
            }
            var dictProblems = missingDicts(row, dictIdCache, dictCodeCache);
            var businessKey = isVersionRow(kind, row)
                    ? rowMapper.versionBusinessKey(kind, row)
                    : rowMapper.businessKey(kind, row);
            if (!dictProblems.isEmpty()) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.MISSING_DICT, String.join("；", dictProblems)));
                continue;
            }
            var target = existing.get(id);
            if (target == null) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.CREATE, null));
                continue;
            }
            var targetKey = isVersionRow(kind, row)
                    ? rowMapper.versionBusinessKey(kind, target)
                    : rowMapper.businessKey(kind, target);
            if (!Objects.equals(businessKey, targetKey)) {
                result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                        SyncPreviewStatus.CONFLICT, "正式区已存在同 ID 的其他配置（" + targetKey + "），请先清理后重试"));
                continue;
            }
            var same = Objects.equals(fingerprint(row), fingerprint(target));
            result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                    same ? SyncPreviewStatus.SAME : SyncPreviewStatus.UPDATE, null));
        }
    }

    /**
     * 收集包内全部行主键（主表行与版本行）
     *
     * @param pkg 同步包
     * @return 行主键集合
     */
    private Set<Long> collectRowIds(SyncPackage pkg) {
        var ids = new LinkedHashSet<Long>();
        for (var kind : SyncObjectKind.values()) {
            var bundle = bundleOf(pkg, kind);
            if (bundle == null) {
                continue;
            }
            addRowIds(ids, rowsOf(bundle));
            addRowIds(ids, rowsOfVersion(bundle));
        }
        return ids;
    }

    /**
     * 把一批行的主键加入集合
     *
     * @param ids  主键集合
     * @param rows 行快照列表
     */
    private void addRowIds(Set<Long> ids, List<Map<String, Object>> rows) {
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id != null) {
                ids.add(id);
            }
        }
    }

    /**
     * 源侧全量清单索引（对象类型 → ID → 版本号集合）
     *
     * @param pkg 同步包
     * @return 清单索引
     */
    private Map<SyncObjectKind, Map<Long, Set<Integer>>> inventoryOf(SyncPackage pkg) {
        var inventory = new LinkedHashMap<SyncObjectKind, Map<Long, Set<Integer>>>();
        for (var kind : SyncObjectKind.values()) {
            if (kind.isSelectable()) {
                inventory.put(kind, new LinkedHashMap<>());
            }
        }
        if (pkg.getSourceInventory() == null) {
            return inventory;
        }
        for (var item : pkg.getSourceInventory()) {
            if (item == null || item.getKind() == null || item.getId() == null) {
                continue;
            }
            var versions = new LinkedHashSet<Integer>();
            if (item.getVersions() != null) {
                versions.addAll(item.getVersions());
            }
            inventory.computeIfAbsent(item.getKind(), _ -> new LinkedHashMap<>()).put(item.getId(), versions);
        }
        return inventory;
    }

    /**
     * 收集一批行的主键（缺主键记为包损坏）
     *
     * @param result 预检结果累加器
     * @param kind   对象类型
     * @param rows   行快照列表
     * @return 主键列表
     */
    private List<Long> rowIdsOf(SyncPreviewResult result, SyncObjectKind kind, List<Map<String, Object>> rows) {
        var ids = new ArrayList<Long>();
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id == null) {
                result.addError(kind.getLabel() + "存在缺少主键的行，同步包已损坏");
            } else {
                ids.add(id);
            }
        }
        return ids;
    }

    /**
     * 取分组行（父 ID → 行列表），分组缺失时返回空列表
     *
     * @param groups  父 ID → 行列表
     * @param ownerId 父 ID
     * @return 行列表
     */
    private List<Map<String, Object>> groupRows(Map<Long, List<Map<String, Object>>> groups, Long ownerId) {
        return groups == null ? List.of() : groups.getOrDefault(ownerId, List.of());
    }

    /**
     * 预检镜像删除项：目标库存在而源侧全量清单不存在的主对象
     *
     * @param result    预检结果累加器
     * @param kind      对象类型
     * @param inventory 源侧全量清单索引
     */
    private void previewExtraObjects(SyncPreviewResult result, SyncObjectKind kind,
                                     Map<SyncObjectKind, Map<Long, Set<Integer>>> inventory) {
        var sourceIds = inventory.getOrDefault(kind, Map.of());
        for (var row : loadAllRows(kind.getEntityClass())) {
            var id = rowMapper.longValue(row, "id");
            if (id == null || sourceIds.containsKey(id)) {
                continue;
            }
            var businessKey = rowMapper.businessKey(kind, row);
            result.addItem(SyncPreviewItem.of(kind, id, businessKey, businessKey,
                    SyncPreviewStatus.DELETE, "正式区存在而测试区已删除"));
        }
    }

    /**
     * 预检镜像删除项：父对象仍在源侧、但该版本号已从测试区删除的版本行
     *
     * @param result    预检结果累加器
     * @param kind      对象类型
     * @param inventory 源侧全量清单索引
     */
    private void previewExtraVersions(SyncPreviewResult result, SyncObjectKind kind,
                                      Map<SyncObjectKind, Map<Long, Set<Integer>>> inventory) {
        var sourceVersions = inventory.getOrDefault(kind, Map.of());
        if (sourceVersions.isEmpty()) {
            return;
        }
        for (var row : loadAllRows(kind.getVersionEntityClass())) {
            var foreignId = rowMapper.longValue(row, kind.getVersionForeignKey());
            var id = rowMapper.longValue(row, "id");
            var versionValue = row.get("version");
            var version = versionValue instanceof Number number ? number.intValue() : null;
            if (id == null || foreignId == null || version == null) {
                continue;
            }
            var allowed = sourceVersions.get(foreignId);
            if (allowed == null || allowed.contains(version)) {
                continue;
            }
            result.addItem(SyncPreviewItem.ofVersion(kind, id, rowMapper.versionBusinessKey(kind, row),
                    SyncPreviewStatus.DELETE, "版本 " + version + " 已从测试区删除"));
        }
    }

    /**
     * 预检字段行对齐：本次同步模型下，目标存在而包内不存在的字段行将被删除
     *
     * @param result 预检结果累加器
     * @param kind   从属对象类型
     * @param bundle 从属数据块（ownerIds 为本次同步的模型）
     */
    private void previewExtraChildren(SyncPreviewResult result, SyncObjectKind kind, SyncObjectBundle bundle) {
        var ownerIds = bundle.getOwnerIds();
        if (ownerIds == null || ownerIds.isEmpty()) {
            return;
        }
        var keepKeys = new LinkedHashSet<String>();
        for (var row : rowsOf(bundle)) {
            keepKeys.add(rowMapper.businessKey(kind, row));
        }
        for (var row : loadAllRows(kind.getEntityClass())) {
            var ownerId = rowMapper.longValue(row, kind.getOwnerForeignKey());
            if (ownerId == null || !ownerIds.contains(ownerId)) {
                continue;
            }
            var businessKey = rowMapper.businessKey(kind, row);
            if (keepKeys.contains(businessKey)) {
                continue;
            }
            result.addItem(SyncPreviewItem.of(kind, rowMapper.longValue(row, "id"), businessKey, businessKey,
                    SyncPreviewStatus.DELETE, "测试区已删除该" + kind.getLabel() + "（" + businessKey + "）"));
        }
    }

    /**
     * 校验钉版本引用完整性：包内任何行钉住的视图版本都必须可解析到内容
     * <p>
     * 与保存工作流时的口径一致（{@code BizDesignService}）：钉住的版本等于视图主行当前版本时视为有效
     * （当前版本内容在主行，版本表只有历史快照）；否则必须命中包内该视图的版本行。
     *
     * @param result 预检结果累加器
     * @param pkg    同步包
     */
    private void checkPinnedRefs(SyncPreviewResult result, SyncPackage pkg) {
        var viewBundle = bundleOf(pkg, SyncObjectKind.BIZ_VIEW);
        if (viewBundle == null) {
            return;
        }
        var codeById = new HashMap<Long, String>();
        var currentVersionByCode = new HashMap<String, Integer>();
        for (var row : rowsOf(viewBundle)) {
            var id = rowMapper.longValue(row, "id");
            var code = row.get("code");
            if (id != null && code instanceof String str) {
                codeById.put(id, str);
                var currentVersion = row.get("version");
                if (currentVersion instanceof Number number) {
                    currentVersionByCode.put(str, number.intValue());
                }
            }
        }
        var versionsByCode = new LinkedHashMap<String, Set<Integer>>();
        for (var row : rowsOfVersion(viewBundle)) {
            var foreignId = rowMapper.longValue(row, SyncObjectKind.BIZ_VIEW.getVersionForeignKey());
            var code = foreignId == null ? null : codeById.get(foreignId);
            var versionValue = row.get("version");
            if (code == null || !(versionValue instanceof Number number)) {
                continue;
            }
            versionsByCode.computeIfAbsent(code, _ -> new LinkedHashSet<>()).add(number.intValue());
        }
        for (var kind : SyncObjectKind.values()) {
            //在线组件的 meta/artifact 是任意 JSON，{code, version} 节点不代表钉住视图
            if (kind == SyncObjectKind.ONLINE_COMP) {
                continue;
            }
            var bundle = bundleOf(pkg, kind);
            if (bundle == null) {
                continue;
            }
            checkPinnedRefsIn(result, kind, rowsOf(bundle), versionsByCode, currentVersionByCode);
            checkPinnedRefsIn(result, kind, rowsOfVersion(bundle), versionsByCode, currentVersionByCode);
        }
    }

    /**
     * 校验一批行里的钉版本引用（编码与版本号必须可解析：包内版本行，或视图主行当前版本）
     *
     * @param result               预检结果累加器
     * @param kind                 行所属对象类型
     * @param rows                 行快照列表
     * @param versionsByCode       包内视图编码 → 版本行号集合
     * @param currentVersionByCode 包内视图编码 → 主行当前版本号
     */
    private void checkPinnedRefsIn(SyncPreviewResult result, SyncObjectKind kind, List<Map<String, Object>> rows,
                                   Map<String, Set<Integer>> versionsByCode,
                                   Map<String, Integer> currentVersionByCode) {
        for (var row : rows) {
            for (var pinned : rowMapper.collectPinnedRefs(row)) {
                var code = String.valueOf(pinned.get(0));
                var versionValue = pinned.get(1);
                var version = versionValue instanceof Number number ? number.intValue() : null;
                if (version == null) {
                    continue;
                }
                var versions = versionsByCode.get(code);
                if (versions != null && versions.contains(version)) {
                    continue;
                }
                var currentVersion = currentVersionByCode.get(code);
                if (currentVersion != null && currentVersion.equals(version)) {
                    continue;
                }
                result.addError(kind.getLabel() + " " + rowMapper.businessKey(kind, row)
                        + " 钉住了视图[" + code + "]版本 " + version + "，包内不存在该视图版本行");
            }
        }
    }

    /**
     * 判断行是否为版本表行（含版本外键属性的即版本行）
     *
     * @param kind 对象类型
     * @param row  行快照
     * @return 版本行返回 true
     */
    private boolean isVersionRow(SyncObjectKind kind, Map<String, Object> row) {
        return kind.hasVersions() && row.containsKey(kind.getVersionForeignKey());
    }

    /**
     * 按批落库一张表的行：每 {@link #WRITE_BATCH_SIZE} 行一个独立事务并提交。
     * <p>每批都以主键做幂等 upsert（存在则全列覆盖更新，不存在则按源 ID 插入），
     * 因此同一份包重复执行安全，失败后重新同步可从中断批次续传。</p>
     *
     * @param batchPrefix 批次标签前缀（对象类型名，日志定位用）
     * @param entityClass 实体类型
     * @param rows        行快照列表
     */
    private void applyRowsBatched(String batchPrefix, Class<?> entityClass, List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        var batches = ListUtils.splitList(rows, WRITE_BATCH_SIZE);
        var committed = 0;
        for (var i = 0; i < batches.size(); i++) {
            var batch = batches.get(i);
            var batchLabel = batchPrefix + "#" + (i + 1) + "/" + batches.size();
            inBatchTran(batchLabel, () -> applyRows(entityClass, batch));
            committed += batch.size();
        }
        log.info("[配置同步] 分批落库完成：{}，表={}，批次数={}，累计行数={}",
                batchPrefix, entityClass.getSimpleName(), batches.size(), committed);
    }

    /**
     * 落库一张表的一批行（已存在的按主键更新，不存在的按源 ID 插入）。
     * <p>逐行写入改为批量写入：新增行一次 batch insert，已存在行一次 batch update，
     * 把与行数同量级的 SQL 往返压到与批次数同量级。</p>
     *
     * @param entityClass 实体类型
     * @param rows        行快照列表
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void applyRows(Class<?> entityClass, List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        var ids = new ArrayList<Long>();
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id != null) {
                ids.add(id);
            }
        }
        Map<Long, Map<String, Object>> existing = loadRows((Class) entityClass, ids);
        List<Object> inserts = new ArrayList<>(rows.size());
        List<Object> updates = new ArrayList<>(rows.size());
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            if (id == null) {
                continue;
            }
            if (existing.containsKey(id)) {
                updates.add(rowMapper.toEntity((Class) entityClass, row));
            } else {
                inserts.add(rowMapper.toEntity((Class) entityClass, row));
            }
        }
        //批量插入：审计列由拦截器按正式区执行超管强制填充（与被替换的逐行插入同口径）
        applyBatchedRows((Class) entityClass, inserts, updates);
    }

    /**
     * 一次批提交新增与更新行：easy-query 的 insertable/updatable 要求实体满足
     * {@link ProxyEntityAvailable}，行快照阶段类型被擦除为 Object，故在本方法内恢复实体泛型。
     *
     * @param entityClass 实体类型
     * @param inserts     待插入实体
     * @param updates     待更新实体
     */
    @SuppressWarnings("unchecked")
    private <T extends ProxyEntityAvailable<T, P>, P extends ProxyEntity<P, T>> void applyBatchedRows(
            Class<T> entityClass, List<Object> inserts, List<Object> updates) {
        if (!inserts.isEmpty()) {
            db.insertable((List<T>) (List<?>) inserts).batch().executeRows();
        }
        //批量更新：按主键全列覆盖，where 条件不做租户过滤（同步请求无租户上下文）
        if (!updates.isEmpty()) {
            var config = Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(entityClass));
            db.updatable((List<T>) (List<?>) updates)
                    .batch()
                    .configure(c -> c.setConfigureArgument(config))
                    .executeRows();
        }
    }

    /**
     * 按主键批量读取目标行（含已逻辑删除行，避免漏判后插入撞主键）
     *
     * @param entityClass 实体类型
     * @param ids         主键集合
     * @return 行主键 → 行快照
     */
    private <T extends ProxyEntityAvailable<T, P>, P extends ProxyEntity<P, T>> Map<Long, Map<String, Object>> loadRows(
            Class<T> entityClass, Collection<Long> ids) {
        var result = new LinkedHashMap<Long, Map<String, Object>>();
        if (ids == null || ids.isEmpty()) {
            return result;
        }
        //忽略逻辑删除以命中已删行，同时忽略租户（同步请求无租户上下文）
        var config = Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(entityClass),
                EasyQueryConfigType.IGNORE_COMP, List.of(entityClass));
        var list = db.queryable(entityClass)
                .configure(c -> c.setConfigureArgument(config))
                .whereByIds(ids)
                .toList();
        for (var entity : list) {
            var row = rowMapper.toRow(entity);
            var id = rowMapper.longValue(row, "id");
            if (id != null) {
                result.put(id, row);
            }
        }
        return result;
    }

    /**
     * 接收端入口冻结守门（fail-closed）：未开启配置冻结的环境不接受任何同步请求，
     * 避免正式区与测试区可同时编辑、同步反过来覆盖测试区的人工改动
     */
    private void assertFrozenForSync() {
        if (!ConfigFreezeGuard.isFrozen()) {
            throw new NotAllowedException("目标环境未开启配置冻结（open-loom.config.freeze=true），不接受配置同步");
        }
    }

    /**
     * 读取一张表当前全部行（逻辑删除行自动过滤，视为不存在）
     *
     * @param entityClass 实体类型
     * @return 行快照列表
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<Map<String, Object>> loadAllRows(Class<?> entityClass) {
        return loadAllRowsOf((Class) entityClass);
    }

    /**
     * 按主键读取目标行（Class&lt;?&gt; 入口，供 inventory 按白名单取行使用）
     *
     * @param entityClass 实体类型
     * @param ids         主键集合
     * @return 主键 → 行快照
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Map<Long, Map<String, Object>> loadRowsOf(Class<?> entityClass, Collection<Long> ids) {
        return loadRows((Class) entityClass, ids);
    }

    /**
     * 读取一张表当前全部行（忽略租户过滤：同步请求无租户上下文，目标库按全库读取）
     *
     * @param entityClass 实体类型
     * @param <T>         实体类型
     * @param <P>         Proxy 类型
     * @return 行快照列表
     */
    private <T extends ProxyEntityAvailable<T, P>, P extends ProxyEntity<P, T>> List<Map<String, Object>> loadAllRowsOf(
            Class<T> entityClass) {
        var rows = new ArrayList<Map<String, Object>>();
        var config = Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(entityClass));
        for (var entity : db.queryable(entityClass)
                .configure(c -> c.setConfigureArgument(config))
                .toList()) {
            rows.add(rowMapper.toRow(entity));
        }
        return rows;
    }

    /**
     * 按外键分组（版本行按父对象 ID、从属行按父对象 ID）
     *
     * @param rows       行快照列表
     * @param foreignKey 外键属性名
     * @return 外键 → 行列表
     */
    private Map<Long, List<Map<String, Object>>> groupByForeignKey(List<Map<String, Object>> rows,
                                                                   String foreignKey) {
        var groups = new LinkedHashMap<Long, List<Map<String, Object>>>();
        for (var row : rows) {
            var foreignId = rowMapper.longValue(row, foreignKey);
            if (foreignId == null) {
                continue;
            }
            groups.computeIfAbsent(foreignId, _ -> new ArrayList<>()).add(row);
        }
        return groups;
    }

    /**
     * 取某对象类型的从属对象类型（如数据模型 → 模型字段）
     *
     * @param owner 父对象类型
     * @return 从属对象类型，没有从属对象返回 null
     */
    private SyncObjectKind childKindOf(SyncObjectKind owner) {
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned() && kind.getOwner() == owner) {
                return kind;
            }
        }
        return null;
    }

    /**
     * 取包内字典行（本次同步未含字典时返回空列表）
     *
     * @param pkg 同步包
     * @return 字典主表行
     */
    private List<Map<String, Object>> dictRowsOf(SyncPackage pkg) {
        var bundle = bundleOf(pkg, SyncObjectKind.DICT);
        return bundle == null ? List.of() : rowsOf(bundle);
    }

    /**
     * 字典编码唯一性校验：包内自身重复、以及目标侧同租户同编码被另一条字典占用
     * <p>
     * 口径与 {@code DictService.addOrUpdate} 一致：租户内编码唯一、跨租户同编码合法，
     * 同 ID 同编码属正常覆盖更新。同步落库绕过 Service 层的这项校验，故在此补齐。
     *
     * @param pkg 同步包
     * @return 问题说明列表（空表示通过）
     */
    private List<String> dictCodeProblems(SyncPackage pkg) {
        var rows = dictRowsOf(pkg);
        if (rows.isEmpty()) {
            return List.of();
        }
        var problems = new ArrayList<>(duplicateDictCodes(rows));
        var codes = new LinkedHashSet<String>();
        for (var row : rows) {
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code)) {
                codes.add(code);
            }
        }
        if (codes.isEmpty()) {
            return problems;
        }
        //跨租户取全部候选行，再按 compId + code 精确比对（同步请求无租户上下文）
        var targets = db.queryable(SysDictEntity.class)
                .configure(c -> c.setConfigureArgument(IGNORE_COMP_ARGUMENT))
                .where(dict -> dict.code().in(codes))
                .toList()
                .stream().map(rowMapper::toRow).toList();
        problems.addAll(conflictingDictCodes(rows, targets));
        return problems;
    }

    /**
     * 包内重复编码检查：同一租户下同一编码出现两个不同 ID 视为包已损坏
     *
     * @param pkgRows 包内字典行
     * @return 问题说明列表
     */
    private List<String> duplicateDictCodes(List<Map<String, Object>> pkgRows) {
        var seen = new LinkedHashMap<String, Long>();
        var problems = new ArrayList<String>();
        for (var row : pkgRows) {
            var code = textValue(row, "code");
            if (StringUtils.isEmpty(code)) {
                continue;
            }
            var id = rowMapper.longValue(row, "id");
            var previous = seen.putIfAbsent(dictCodeKey(row, code), id);
            if (previous != null && !Objects.equals(previous, id)) {
                problems.add("同步包内存在重复的字典编码[" + code + "]（ID " + previous + " 与 " + id + "）");
            }
        }
        return problems;
    }

    /**
     * 目标侧编码占用检查：同租户同编码命中的目标行，其 ID 必须与包内一致
     *
     * @param pkgRows    包内字典行
     * @param targetRows 目标侧同编码的行（可能来自多个租户）
     * @return 问题说明列表
     */
    private List<String> conflictingDictCodes(List<Map<String, Object>> pkgRows,
                                              List<Map<String, Object>> targetRows) {
        var pkgIds = new LinkedHashMap<String, Long>();
        for (var row : pkgRows) {
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code)) {
                pkgIds.putIfAbsent(dictCodeKey(row, code), rowMapper.longValue(row, "id"));
            }
        }
        var reported = new LinkedHashSet<String>();
        var problems = new ArrayList<String>();
        for (var row : targetRows) {
            var code = textValue(row, "code");
            if (StringUtils.isEmpty(code)) {
                continue;
            }
            var key = dictCodeKey(row, code);
            if (!pkgIds.containsKey(key)) {
                continue;
            }
            var targetId = rowMapper.longValue(row, "id");
            if (Objects.equals(pkgIds.get(key), targetId)) {
                continue;
            }
            if (reported.add(key)) {
                problems.add("字典编码[" + code + "]在正式区已被其他字典（ID " + targetId
                        + "）占用，请先在正式区清理该字典或调整测试区编码");
            }
        }
        return problems;
    }

    /**
     * 编码唯一性的比对键：租户 + 编码（跨租户同编码互不冲突）
     *
     * @param row  字典行
     * @param code 字典编码
     * @return 比对键
     */
    private String dictCodeKey(Map<String, Object> row, String code) {
        var compId = rowMapper.longValue(row, "compId");
        return (compId == null ? "0" : compId.toString()) + "/" + code;
    }

    /**
     * 在线组件可用性校验：包内组件必须已发布、无未发布草稿、编码唯一，且停用组件不被包内页面/视图引用。
     * <p>
     * 正式区冻结后组件只能由同步写入，这里的判定等同于组件在正式区运行时能否被加载。
     *
     * @param pkg 同步包
     * @return 阻断原因与提示
     */
    private OnlineCompCheck onlineCompChecks(SyncPackage pkg) {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        var bundle = bundleOf(pkg, SyncObjectKind.ONLINE_COMP);
        if (bundle == null || rowsOf(bundle).isEmpty()) {
            return new OnlineCompCheck(errors, warnings);
        }
        var rows = rowsOf(bundle);
        errors.addAll(onlineCompRowProblems(rows, referencedOnlineCompCodes(pkg)));
        checkOnlineCompCodeConflicts(pkg, rows, errors, warnings);
        errors.addAll(conflictingOnlineCompVersions(pkg));
        return new OnlineCompCheck(errors, warnings);
    }

    /**
     * 包内组件行自身的问题（纯判定，不查库）
     * <p>
     * 正式区冻结后组件只能由同步写入，这里的判定等同于组件在正式区运行时能否被加载：
     * 带草稿、未发布、被包内页面/视图引用的停用组件都会让同步后的页面失效。
     *
     * @param rows            包内组件主行
     * @param referencedCodes 包内页面/视图引用的组件编码
     * @return 阻断原因
     */
    private List<String> onlineCompRowProblems(List<Map<String, Object>> rows, Set<String> referencedCodes) {
        var errors = new ArrayList<String>();
        var idByCode = new LinkedHashMap<String, Long>();
        for (var row : rows) {
            var id = rowMapper.longValue(row, "id");
            var code = textValue(row, "code");
            if (StringUtils.isEmpty(code)) {
                errors.add("在线组件[ID " + id + "]缺少组件编码，同步包已损坏");
                continue;
            }
            var label = onlineCompLabel(row);
            if (hasUnpublishedDraft(row)) {
                errors.add(label + "存在未发布草稿，请先在测试区发布或放弃草稿后再同步");
            }
            if (!isPublished(row)) {
                errors.add(label + "尚未发布，无法在正式区运行");
            }
            if (Boolean.FALSE.equals(rowMapper.value(row, "enable")) && referencedCodes.contains(code)) {
                errors.add(label + "已停用，但被本次同步的页面/视图引用");
            }
            var previous = idByCode.putIfAbsent(code, id);
            if (previous != null && !Objects.equals(previous, id)) {
                errors.add("同步包内存在重复的在线组件编码[" + code + "]（ID " + previous + " 与 " + id + "）");
            }
        }
        return errors;
    }

    /**
     * 收集包内页面/视图引用的在线组件编码（运行时按当前主行内容加载，故只看主行）
     *
     * @param pkg 同步包
     * @return 组件编码集合
     */
    private Set<String> referencedOnlineCompCodes(SyncPackage pkg) {
        var codes = new LinkedHashSet<String>();
        for (var kind : List.of(SyncObjectKind.BIZ_VIEW, SyncObjectKind.DYNAMIC_PAGE)) {
            var bundle = bundleOf(pkg, kind);
            if (bundle == null) {
                continue;
            }
            for (var row : rowsOf(bundle)) {
                codes.addAll(rowMapper.collectOnlineCompCodes(row));
            }
        }
        return codes;
    }

    /**
     * 组件展示标签：名称(编码)
     *
     * @param row 组件行
     * @return 展示标签
     */
    private String onlineCompLabel(Map<String, Object> row) {
        var name = textValue(row, "name");
        var code = textValue(row, "code");
        return "在线组件[" + (StringUtils.isEmpty(name) ? "-" : name) + "("
                + (code == null ? "-" : code) + ")]";
    }

    /**
     * 是否带未发布草稿：草稿保存时间或任一草稿内容非空
     *
     * @param row 组件行
     * @return 有草稿返回 true
     */
    private boolean hasUnpublishedDraft(Map<String, Object> row) {
        return rowMapper.value(row, "draftUpdateTime") != null
                || hasText(row, "draftMeta")
                || hasText(row, "draftSourcePc")
                || hasText(row, "draftSourceMobile");
    }

    /**
     * 行内文本属性是否非空
     *
     * @param row  行快照
     * @param prop 属性名
     * @return 非空返回 true
     */
    private boolean hasText(Map<String, Object> row, String prop) {
        return StringUtils.isNotEmpty(textValue(row, prop));
    }

    /**
     * 组件是否为已发布状态（行快照中的状态可能是枚举或反序列化后的枚举名）
     *
     * @param row 组件行
     * @return 已发布返回 true
     */
    private boolean isPublished(Map<String, Object> row) {
        var status = rowMapper.value(row, "status");
        return status != null && OnlineCompStatus.PUBLISHED.name().equals(String.valueOf(status));
    }

    /**
     * 目标侧同编码占用检查：同编码但不同 ID 的目标行，若镜像删除不会清理则阻断，否则仅提示
     *
     * @param pkg      同步包
     * @param pkgRows  包内组件行
     * @param errors   阻断原因累加器
     * @param warnings 提示信息累加器
     */
    private void checkOnlineCompCodeConflicts(SyncPackage pkg, List<Map<String, Object>> pkgRows,
                                              List<String> errors, List<String> warnings) {
        var codes = onlineCompCodesOf(pkgRows);
        if (codes.isEmpty()) {
            return;
        }
        var targetRows = db.queryable(SysOnlineCompEntity.class)
                .configure(c -> c.setConfigureArgument(ONLINE_COMP_ARGUMENT))
                .where(oc -> oc.code().in(codes))
                .toList();
        if (targetRows.isEmpty()) {
            return;
        }
        var targetSnapshots = new ArrayList<Map<String, Object>>();
        for (var entity : targetRows) {
            targetSnapshots.add(rowMapper.toRow(entity));
        }
        var sourceIds = inventoryOf(pkg).getOrDefault(SyncObjectKind.ONLINE_COMP, Map.of()).keySet();
        onlineCompCodeConflicts(pkgRows, targetSnapshots, sourceIds, errors, warnings);
    }

    /**
     * 目标侧同编码占用判定（纯判定）
     *
     * @param pkgRows    包内组件行
     * @param targetRows 目标侧同编码组件行
     * @param sourceIds  源侧全量组件 ID（不在其中的目标行会被镜像删除）
     * @param errors     阻断原因累加器
     * @param warnings   提示信息累加器
     */
    private void onlineCompCodeConflicts(List<Map<String, Object>> pkgRows, List<Map<String, Object>> targetRows,
                                         Set<Long> sourceIds, List<String> errors, List<String> warnings) {
        var pkgIdByCode = new LinkedHashMap<String, Long>();
        for (var row : pkgRows) {
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code)) {
                pkgIdByCode.putIfAbsent(code, rowMapper.longValue(row, "id"));
            }
        }
        var reported = new LinkedHashSet<String>();
        for (var target : targetRows) {
            var code = textValue(target, "code");
            if (StringUtils.isEmpty(code) || !pkgIdByCode.containsKey(code)) {
                continue;
            }
            var targetId = rowMapper.longValue(target, "id");
            if (Objects.equals(pkgIdByCode.get(code), targetId) || !reported.add(code)) {
                continue;
            }
            if (sourceIds.contains(targetId)) {
                //目标行仍在源侧清单中，镜像删除不会清理它 → 同步后同编码两条并存
                errors.add("在线组件编码[" + code + "]在正式区已被另一条组件（ID " + targetId
                        + "）占用，同步后将出现同编码两条，运行时按编码加载组件的结果不确定");
            } else {
                //目标行会被镜像删除：不阻断，但解释预检中即将出现的删除行
                warnings.add("正式区存在同编码在线组件[" + code + "]（ID " + targetId
                        + "），该行不在测试区清单内，预检会列出对应的删除行");
            }
        }
    }

    /**
     * 目标侧版本唯一约束预检：同组件同版本号但行主键不同，写入会撞唯一索引并整包回滚
     *
     * @param pkg 同步包
     * @return 问题说明列表
     */
    private List<String> conflictingOnlineCompVersions(SyncPackage pkg) {
        var bundle = bundleOf(pkg, SyncObjectKind.ONLINE_COMP);
        if (bundle == null) {
            return List.of();
        }
        var rows = rowsOfVersion(bundle);
        if (rows.isEmpty()) {
            return List.of();
        }
        var compIds = new LinkedHashSet<Long>();
        for (var row : rows) {
            var compId = rowMapper.longValue(row, "compId");
            if (compId != null) {
                compIds.add(compId);
            }
        }
        if (compIds.isEmpty()) {
            return List.of();
        }
        var targets = db.queryable(SysOnlineCompVersionEntity.class)
                .configure(c -> c.setConfigureArgument(ONLINE_COMP_VERSION_ARGUMENT))
                .where(v -> v.compId().in(compIds))
                .toList();
        var targetSnapshots = new ArrayList<Map<String, Object>>();
        for (var entity : targets) {
            targetSnapshots.add(rowMapper.toRow(entity));
        }
        return onlineCompVersionConflicts(rows, targetSnapshots);
    }

    /**
     * 同组件同版本号但主键不同（纯判定：写入会撞唯一索引并整包回滚）
     *
     * @param pkgRows    包内版本行
     * @param targetRows 目标侧同组件版本行
     * @return 问题说明列表
     */
    private List<String> onlineCompVersionConflicts(List<Map<String, Object>> pkgRows,
                                                    List<Map<String, Object>> targetRows) {
        var idByKey = new LinkedHashMap<String, Long>();
        for (var row : pkgRows) {
            var key = versionKey(rowMapper.longValue(row, "compId"), rowMapper.longValue(row, "version"));
            if (key != null) {
                idByKey.putIfAbsent(key, rowMapper.longValue(row, "id"));
            }
        }
        if (idByKey.isEmpty()) {
            return List.of();
        }
        var problems = new ArrayList<String>();
        var reported = new LinkedHashSet<String>();
        for (var target : targetRows) {
            var compId = rowMapper.longValue(target, "compId");
            var version = rowMapper.longValue(target, "version");
            var key = versionKey(compId, version);
            if (key == null || !idByKey.containsKey(key)) {
                continue;
            }
            var targetId = rowMapper.longValue(target, "id");
            if (Objects.equals(idByKey.get(key), targetId) || !reported.add(key)) {
                continue;
            }
            problems.add("正式区已存在同一在线组件的相同版本号（组件ID " + compId + "，版本 " + version
                    + "，行ID " + targetId + "），与本次同步的版本行主键不同，写入会违反版本唯一约束");
        }
        return problems;
    }

    /**
     * 组件版本唯一键：组件 ID + 版本号
     *
     * @param compId  组件 ID
     * @param version 版本号
     * @return 唯一键，缺任一值返回 null
     */
    private String versionKey(Long compId, Long version) {
        return compId == null || version == null ? null : compId + "/" + version;
    }

    /**
     * 页面/视图引用的在线组件缺失提示：包内未带且正式区没有可用同编码组件时提示（不阻断）
     *
     * @param result 预检结果累加器
     * @param pkg    同步包
     */
    private void checkOnlineCompRefs(SyncPreviewResult result, SyncPackage pkg) {
        var refs = referencedOnlineCompCodes(pkg);
        if (refs.isEmpty()) {
            return;
        }
        var bundle = bundleOf(pkg, SyncObjectKind.ONLINE_COMP);
        var pkgCodes = bundle == null ? Set.<String>of() : onlineCompCodesOf(rowsOf(bundle));
        //包内未带时看正式区是否已有可用组件（已发布且启用：运行时能加载，无需提示）
        var notInPackage = refs.stream().filter(code -> !pkgCodes.contains(code)).toList();
        var available = notInPackage.isEmpty() ? Set.<String>of() : availableOnlineCompCodes(notInPackage);
        for (var code : unavailableOnlineCompCodes(refs, pkgCodes, available)) {
            result.getWarnings().add("页面/视图引用了在线组件[" + code + "]，同步后正式区可能显示组件缺失");
        }
    }

    /**
     * 正式区当前可用的组件编码（已发布且启用：运行时能按编码加载）
     *
     * @param codes 待查询的组件编码
     * @return 可用编码集合
     */
    private Set<String> availableOnlineCompCodes(Collection<String> codes) {
        var available = new LinkedHashSet<String>();
        for (var entity : db.queryable(SysOnlineCompEntity.class)
                .configure(c -> c.setConfigureArgument(ONLINE_COMP_ARGUMENT))
                .where(oc -> oc.code().in(codes))
                .toList()) {
            var row = rowMapper.toRow(entity);
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code) && isPublished(row)
                    && !Boolean.FALSE.equals(rowMapper.value(row, "enable"))) {
                available.add(code);
            }
        }
        return available;
    }

    /**
     * 预检组织引用：包内工作流（主行与历史版本行）引用的角色/岗位/部门编码、人员账号必须在正式区可解析。
     * <p>
     * 组织数据由各环境独立维护、不在同步清单内，同步只搬运业务键，因此按引用用途区分处理：
     * 阻断——源侧即缺失、人工节点展开后零人、字段权限角色条件缺失（规则会静默不命中，存在放权风险）、
     * 子流程固定发起人缺失（子流程无法启动）；
     * 提示——部分人员/组织项缺失或停用、抄送人解析不到、上一节点指定人员范围失效
     * （范围收紧不会放松校验，属可恢复问题）。
     *
     * @param pkg 同步包
     * @return 阻断与提示（阻断非空时不可执行）
     */
    private OrgCheckResult checkOrgRefs(SyncPackage pkg) {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        var refs = pkg == null ? null : pkg.getOrgRefs();
        if (refs == null) {
            return new OrgCheckResult(errors, warnings);
        }
        //源侧就解析不到的引用属于源头错误：正式区无从补救，直接阻断
        errors.addAll(refs.getSourceProblems());
        warnings.addAll(refs.getWarnings());
        if (refs.isEmpty()) {
            return new OrgCheckResult(errors, warnings);
        }
        var org = loadOrgLookup(refs);
        var missingFieldPermRoles = missingCodes(refs.getFieldPermRoleCodes(), org.roleIdByCode().keySet());
        if (!missingFieldPermRoles.isEmpty()) {
            errors.add("正式区缺少字段权限角色条件引用的角色编码" + missingFieldPermRoles
                    + "，字段权限规则将不生效（可能导致字段被放权），请先在正式区创建对应角色后重新同步");
        }
        var missingInitiators = missingCodes(upperAll(refs.getInitiatorAccounts()), org.userIdByAccount().keySet());
        if (!missingInitiators.isEmpty()) {
            errors.add("正式区缺少子流程固定发起人账号" + missingInitiators
                    + "，子流程将无法启动，请先在正式区创建对应人员");
        }
        for (var entry : refs.getManualAssignees().entrySet()) {
            var node = entry.getValue();
            if (node == null || !node.hasAny()) {
                continue;
            }
            if (org.expand(node).isEmpty()) {
                errors.add("人工节点[" + entry.getKey() + "]配置的角色/岗位/部门/人员在正式区展开后没有任何可用审批人，"
                        + "流程将无法流转到该节点，请先在正式区补录组织数据或调整工作流");
                continue;
            }
            addNodeRefWarnings(warnings, "人工节点[" + entry.getKey() + "]", node, org);
        }
        for (var entry : refs.getCcRecipients().entrySet()) {
            var node = entry.getValue();
            if (node == null || !node.hasAny()) {
                continue;
            }
            if (org.expand(node).isEmpty()) {
                warnings.add("抄送节点[" + entry.getKey() + "]配置的抄送人在正式区解析不到任何人员，同步后将不会产生抄送记录");
                continue;
            }
            addNodeRefWarnings(warnings, "抄送节点[" + entry.getKey() + "]", node, org);
        }
        for (var entry : refs.getPrevScopes().entrySet()) {
            var node = entry.getValue();
            if (node == null || !node.hasAny()) {
                continue;
            }
            var problems = nodeRefProblems(node, org);
            if (!problems.isEmpty()) {
                warnings.add("人工节点[" + entry.getKey() + "]的「上一节点指定人员」范围中，"
                        + String.join("、", problems) + "，范围将按剩余条件收紧");
            }
        }
        return new OrgCheckResult(errors, warnings);
    }

    /**
     * 追加节点级引用问题提示（部分组织项缺失或停用：该部分人员解析不到，其余配置照常生效）
     *
     * @param warnings 提示收集器
     * @param prefix   节点前缀（含节点名称）
     * @param node     节点级四组业务键
     * @param org      正式区组织数据索引
     */
    private void addNodeRefWarnings(List<String> warnings, String prefix, SyncOrgRefs.NodeAssignees node,
                                    OrgLookup org) {
        var problems = nodeRefProblems(node, org);
        if (!problems.isEmpty()) {
            warnings.add(prefix + "引用的" + String.join("、", problems) + "，相关审批人/抄送人将解析不到");
        }
    }

    /**
     * 节点级四组业务键在正式区的缺失/停用说明
     *
     * @param node 节点级四组业务键
     * @param org  正式区组织数据索引
     * @return 问题说明列表（空表示全部可解析且启用）
     */
    private List<String> nodeRefProblems(SyncOrgRefs.NodeAssignees node, OrgLookup org) {
        var problems = new ArrayList<String>();
        addRefProblems(problems, "角色编码", node.getRoleCodes(), org.roleIdByCode().keySet(),
                org.disabledRoleCodes());
        addRefProblems(problems, "岗位编码", node.getPostCodes(), org.postIdByCode().keySet(),
                org.disabledPostCodes());
        addRefProblems(problems, "部门编码", node.getDeptCodes(), org.deptIdByCode().keySet(),
                org.disabledDeptCodes());
        addRefProblems(problems, "人员账号", upperAll(node.getAccounts()), org.userIdByAccount().keySet(),
                org.disabledAccounts());
        return problems;
    }

    /**
     * 追加一类引用的缺失与停用说明
     *
     * @param problems 说明收集器
     * @param label    引用类型名称
     * @param expected 引用到的业务键
     * @param existing 正式区存在的业务键
     * @param disabled 正式区已停用的业务键
     */
    private static void addRefProblems(List<String> problems, String label, Set<String> expected,
                                       Set<String> existing, Set<String> disabled) {
        if (expected == null || expected.isEmpty()) {
            return;
        }
        var missing = missingCodes(expected, existing);
        if (!missing.isEmpty()) {
            problems.add(label + missing + "在正式区不存在");
        }
        var off = expected.stream().filter(v -> existing.contains(v) && disabled.contains(v)).sorted().toList();
        if (!off.isEmpty()) {
            problems.add(label + off + "在正式区已停用");
        }
    }

    /**
     * 求缺失的业务键（保持排序，便于人工核对）
     *
     * @param expected 引用到的业务键
     * @param existing 正式区存在的业务键
     * @return 缺失业务键
     */
    private static List<String> missingCodes(Set<String> expected, Set<String> existing) {
        if (expected == null || expected.isEmpty()) {
            return List.of();
        }
        return expected.stream().filter(code -> !existing.contains(code)).sorted().toList();
    }

    /**
     * 账号集合统一大写（账号比对忽略大小写）
     *
     * @param accounts 账号集合
     * @return 大写账号集合
     */
    private static Set<String> upperAll(Collection<String> accounts) {
        var result = new LinkedHashSet<String>();
        if (accounts == null) {
            return result;
        }
        for (var account : accounts) {
            if (account != null) {
                result.add(upper(account));
            }
        }
        return result;
    }

    /**
     * 账号统一大写（与人员账号唯一性校验、运行时解析同口径）
     *
     * @param value 账号
     * @return 大写账号
     */
    private static String upper(String value) {
        return value.toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * 加载正式区组织数据索引：业务键→ID、关联人员、停用项与启用用户集合（跨租户，同步请求无租户上下文）
     *
     * @param refs 包内组织引用清单
     * @return 组织数据索引
     */
    private OrgLookup loadOrgLookup(SyncOrgRefs refs) {
        var roleIdByCode = new LinkedHashMap<String, Long>();
        var disabledRoleCodes = new LinkedHashSet<String>();
        if (!refs.getRoleCodes().isEmpty()) {
            for (var role : db.queryable(SysRoleEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysRoleEntity.class)))
                    .where(r -> r.code().in(refs.getRoleCodes()))
                    .toList()) {
                if (StringUtils.isNotEmpty(role.getCode())) {
                    roleIdByCode.put(role.getCode(), role.getId());
                    if (!Boolean.TRUE.equals(role.getEnable())) {
                        disabledRoleCodes.add(role.getCode());
                    }
                }
            }
        }
        var postIdByCode = new LinkedHashMap<String, Long>();
        var disabledPostCodes = new LinkedHashSet<String>();
        if (!refs.getPostCodes().isEmpty()) {
            for (var post : db.queryable(SysPostEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysPostEntity.class)))
                    .where(p -> p.code().in(refs.getPostCodes()))
                    .toList()) {
                if (StringUtils.isNotEmpty(post.getCode())) {
                    postIdByCode.put(post.getCode(), post.getId());
                    if (!Boolean.TRUE.equals(post.getEnable())) {
                        disabledPostCodes.add(post.getCode());
                    }
                }
            }
        }
        var deptIdByCode = new LinkedHashMap<String, Long>();
        var disabledDeptCodes = new LinkedHashSet<String>();
        if (!refs.getDeptCodes().isEmpty()) {
            for (var dept : db.queryable(SysDeptEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysDeptEntity.class)))
                    .where(d -> d.code().in(refs.getDeptCodes()))
                    .toList()) {
                if (StringUtils.isNotEmpty(dept.getCode())) {
                    deptIdByCode.put(dept.getCode(), dept.getId());
                    if (!Boolean.TRUE.equals(dept.getEnable())) {
                        disabledDeptCodes.add(dept.getCode());
                    }
                }
            }
        }
        var userIdByAccount = new LinkedHashMap<String, Long>();
        var disabledAccounts = new LinkedHashSet<String>();
        var accounts = upperAll(refs.getAccounts());
        if (!accounts.isEmpty()) {
            for (var user : db.queryable(SysUserEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysUserEntity.class)))
                    .where(u -> u.account().in(accounts))
                    .toList()) {
                if (StringUtils.isNotEmpty(user.getAccount())) {
                    var key = upper(user.getAccount());
                    userIdByAccount.put(key, user.getId());
                    if (!Boolean.TRUE.equals(user.getEnable())) {
                        disabledAccounts.add(key);
                    }
                }
            }
        }
        //角色/岗位直接关联人员；部门经岗位间接关联人员（与运行时自定义审批人的展开口径一致，不含子部门）
        var usersByRoleId = new LinkedHashMap<Long, Set<Long>>();
        if (!roleIdByCode.isEmpty()) {
            for (var relation : db.queryable(SysUserRoleEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysUserRoleEntity.class)))
                    .where(ur -> ur.roleId().in(new ArrayList<>(roleIdByCode.values())))
                    .toList()) {
                usersByRoleId.computeIfAbsent(relation.getRoleId(), _ -> new LinkedHashSet<>())
                        .add(relation.getUserId());
            }
        }
        var postIdsByDept = new LinkedHashMap<Long, List<Long>>();
        if (!deptIdByCode.isEmpty()) {
            for (var relation : db.queryable(SysPostDeptEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysPostDeptEntity.class)))
                    .where(pd -> pd.deptId().in(new ArrayList<>(deptIdByCode.values())))
                    .toList()) {
                postIdsByDept.computeIfAbsent(relation.getDeptId(), _ -> new ArrayList<>())
                        .add(relation.getPostId());
            }
        }
        var allPostIds = new LinkedHashSet<>(postIdByCode.values());
        postIdsByDept.values().forEach(allPostIds::addAll);
        var usersByPostId = new LinkedHashMap<Long, Set<Long>>();
        if (!allPostIds.isEmpty()) {
            for (var relation : db.queryable(SysUserPostEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysUserPostEntity.class)))
                    .where(up -> up.postId().in(new ArrayList<>(allPostIds)))
                    .toList()) {
                usersByPostId.computeIfAbsent(relation.getPostId(), _ -> new LinkedHashSet<>())
                        .add(relation.getUserId());
            }
        }
        var usersByDeptId = new LinkedHashMap<Long, Set<Long>>();
        postIdsByDept.forEach((deptId, postIds) -> {
            var users = new LinkedHashSet<Long>();
            for (var postId : postIds) {
                users.addAll(usersByPostId.getOrDefault(postId, Set.of()));
            }
            usersByDeptId.put(deptId, users);
        });
        var candidates = new LinkedHashSet<>(userIdByAccount.values());
        usersByRoleId.values().forEach(candidates::addAll);
        usersByPostId.values().forEach(candidates::addAll);
        usersByDeptId.values().forEach(candidates::addAll);
        var enabledUserIds = new LinkedHashSet<Long>();
        if (!candidates.isEmpty()) {
            enabledUserIds.addAll(db.queryable(SysUserEntity.class)
                    .configure(c -> c.setConfigureArgument(syncArgument(SysUserEntity.class)))
                    .where(u -> u.id().in(new ArrayList<>(candidates)))
                    .where(u -> u.enable().eq(true))
                    .selectColumn(u -> u.id())
                    .toList());
        }
        return new OrgLookup(roleIdByCode, postIdByCode, deptIdByCode, userIdByAccount,
                usersByRoleId, usersByPostId, usersByDeptId, enabledUserIds,
                disabledRoleCodes, disabledPostCodes, disabledDeptCodes, disabledAccounts);
    }

    /**
     * 构造跨租户查询参数（同步请求无租户上下文，组织数据判定不按租户过滤）
     *
     * @param entityClass 实体类型
     * @return 查询参数
     */
    private static Map<EasyQueryConfigType, Object> syncArgument(Class<?> entityClass) {
        return Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(entityClass));
    }

    /**
     * 组织引用预检结论
     *
     * @param errors   阻断原因（非空表示不可执行）
     * @param warnings 提示信息（不阻断，需人工关注）
     */
    private record OrgCheckResult(List<String> errors, List<String> warnings) {
    }

    /**
     * 正式区组织数据索引（工作流引用解析的判定依据）
     *
     * @param roleIdByCode      角色编码 → 角色 ID（仅存在的）
     * @param postIdByCode      岗位编码 → 岗位 ID（仅存在的）
     * @param deptIdByCode      部门编码 → 部门 ID（仅存在的）
     * @param userIdByAccount   账号（大写）→ 用户 ID（仅存在的）
     * @param usersByRoleId     角色 ID → 用户 ID 集合
     * @param usersByPostId     岗位 ID → 用户 ID 集合
     * @param usersByDeptId     部门 ID → 用户 ID 集合（部门 → 岗位 → 用户）
     * @param enabledUserIds    启用的用户 ID 集合
     * @param disabledRoleCodes 已停用的角色编码
     * @param disabledPostCodes 已停用的岗位编码
     * @param disabledDeptCodes 已停用的部门编码
     * @param disabledAccounts  已停用的账号（大写）
     */
    private record OrgLookup(Map<String, Long> roleIdByCode, Map<String, Long> postIdByCode,
                             Map<String, Long> deptIdByCode, Map<String, Long> userIdByAccount,
                             Map<Long, Set<Long>> usersByRoleId, Map<Long, Set<Long>> usersByPostId,
                             Map<Long, Set<Long>> usersByDeptId, Set<Long> enabledUserIds,
                             Set<String> disabledRoleCodes, Set<String> disabledPostCodes,
                             Set<String> disabledDeptCodes, Set<String> disabledAccounts) {
        /**
         * 展开节点级四组业务键为实际可用人员（并集去重，仅保留启用用户）
         *
         * @param node 节点级四组业务键
         * @return 用户 ID 集合（可能为空）
         */
        Set<Long> expand(SyncOrgRefs.NodeAssignees node) {
            var ids = new LinkedHashSet<Long>();
            for (var account : node.getAccounts()) {
                var userId = userIdByAccount.get(upper(account));
                if (userId != null) {
                    ids.add(userId);
                }
            }
            addUsers(ids, node.getRoleCodes(), roleIdByCode, usersByRoleId);
            addUsers(ids, node.getPostCodes(), postIdByCode, usersByPostId);
            addUsers(ids, node.getDeptCodes(), deptIdByCode, usersByDeptId);
            var enabled = new LinkedHashSet<Long>();
            for (var id : ids) {
                if (enabledUserIds.contains(id)) {
                    enabled.add(id);
                }
            }
            return enabled;
        }

        /**
         * 把一个业务键分组的关联人员加入集合
         *
         * @param target    用户 ID 集合（原地追加）
         * @param codes     业务键
         * @param idByCode  业务键 → ID
         * @param usersById ID → 用户 ID 集合
         */
        private static void addUsers(Set<Long> target, Set<String> codes, Map<String, Long> idByCode,
                                     Map<Long, Set<Long>> usersById) {
            for (var code : codes) {
                var id = idByCode.get(code);
                if (id != null) {
                    target.addAll(usersById.getOrDefault(id, Set.of()));
                }
            }
        }
    }

    /**
     * 同步后仍缺失的组件编码（纯判定：包内未带且正式区无可用同编码组件）
     *
     * @param refs      页面/视图引用的编码
     * @param pkgCodes  包内组件编码
     * @param available 正式区可用组件编码
     * @return 缺失编码
     */
    private List<String> unavailableOnlineCompCodes(Collection<String> refs, Set<String> pkgCodes,
                                                    Set<String> available) {
        return refs.stream().filter(code -> !pkgCodes.contains(code) && !available.contains(code)).toList();
    }

    /**
     * 从组件行集合提取编码（跳过空编码）
     *
     * @param rows 组件行
     * @return 编码集合（保持出现顺序，去重）
     */
    private Set<String> onlineCompCodesOf(List<Map<String, Object>> rows) {
        var codes = new LinkedHashSet<String>();
        if (rows == null) {
            return codes;
        }
        for (var row : rows) {
            var code = textValue(row, "code");
            if (StringUtils.isNotEmpty(code)) {
                codes.add(code);
            }
        }
        return codes;
    }

    /**
     * 取行内的字符串属性值
     *
     * @param row  行快照
     * @param prop 属性名
     * @return 字符串值，非字符串或缺失返回 null
     */
    private String textValue(Map<String, Object> row, String prop) {
        var value = rowMapper.value(row, prop);
        return value instanceof String str ? str : null;
    }

    /**
     * 校验行内引用的字典在正式区是否存在（包内已带的字典视为存在，仍缺失时阻断并提示）
     *
     * @param row           行快照
     * @param dictIdCache   字典 ID 存在性缓存
     * @param dictCodeCache 字典编码存在性缓存
     * @return 缺失说明列表（空表示全部存在）
     */
    private List<String> missingDicts(Map<String, Object> row, Map<Long, Boolean> dictIdCache,
                                      Map<String, Boolean> dictCodeCache) {
        var problems = new ArrayList<String>();
        for (var dictId : rowMapper.collectDictIds(row)) {
            var exists = dictIdCache.computeIfAbsent(dictId, id -> dictExists(id));
            if (!exists) {
                problems.add("字典[" + dictId + "]在正式区不存在");
            }
        }
        for (var code : rowMapper.collectDictCodes(row)) {
            var exists = dictCodeCache.computeIfAbsent(code, value -> dictCodeExists(value));
            if (!exists) {
                problems.add("字典编码[" + code + "]在正式区不存在");
            }
        }
        return problems;
    }

    /**
     * 字典主键是否存在（跨租户判定，不受请求上下文租户影响）
     *
     * @param dictId 字典主键
     * @return 存在返回 true
     */
    private boolean dictExists(Long dictId) {
        if (dictId == null) {
            return true;
        }
        return db.queryable(SysDictEntity.class)
                .configure(c -> c.setConfigureArgument(IGNORE_COMP_ARGUMENT))
                .whereById(dictId)
                .any();
    }

    /**
     * 字典编码是否存在（跨租户判定）
     *
     * @param code 字典编码
     * @return 存在返回 true
     */
    private boolean dictCodeExists(String code) {
        if (StringUtils.isEmpty(code)) {
            return true;
        }
        return db.queryable(SysDictEntity.class)
                .configure(c -> c.setConfigureArgument(IGNORE_COMP_ARGUMENT))
                .where(dict -> dict.code().eq(code))
                .any();
    }

    /**
     * 内容指纹：排除审计字段后按规范化 JSON 比较（两侧都经 JSON 往返，消除类型与时间格式差异）
     *
     * @param row 行快照
     * @return 内容指纹
     */
    private String fingerprint(Map<String, Object> row) {
        return digest.rowDigest(row);
    }

    /**
     * 取同步包中某对象类型的数据块
     *
     * @param pkg  同步包
     * @param kind 对象类型
     * @return 数据块，包内没有该类型返回 null
     */
    private SyncObjectBundle bundleOf(SyncPackage pkg, SyncObjectKind kind) {
        if (pkg == null || pkg.getBundles() == null) {
            return null;
        }
        for (var bundle : pkg.getBundles()) {
            if (bundle != null && bundle.getKind() == kind) {
                return bundle;
            }
        }
        return null;
    }

    /**
     * 取数据块主表行（null 安全）
     *
     * @param bundle 数据块
     * @return 主表行列表
     */
    private List<Map<String, Object>> rowsOf(SyncObjectBundle bundle) {
        return bundle.getRows() == null ? List.of() : bundle.getRows();
    }

    /**
     * 取数据块版本行（null 安全）
     *
     * @param bundle 数据块
     * @return 版本行列表
     */
    private List<Map<String, Object>> rowsOfVersion(SyncObjectBundle bundle) {
        return bundle.getVersionRows() == null ? List.of() : bundle.getVersionRows();
    }

    /**
     * 同步来源环境名称（审计留痕）
     *
     * @param pkg 同步包
     * @return 来源环境名称
     */
    private String sourceName(@Nullable SyncPackage pkg) {
        return pkg == null ? "-" : (pkg.getManifest() == null ? "-" : blankToDash(pkg.getManifest().getSourceName()));
    }

    /**
     * 同步发起人（审计留痕）
     *
     * @param pkg 同步包
     * @return 发起人账号
     */
    private String operator(@Nullable SyncPackage pkg) {
        return pkg == null ? "-" : (pkg.getManifest() == null ? "-" : blankToDash(pkg.getManifest().getOperator()));
    }

    /**
     * 空字符串归一为占位符（审计日志可读性）
     *
     * @param value 原始值
     * @return 非空值或 "-"
     */
    private String blankToDash(String value) {
        return StringUtils.isEmpty(value) ? "-" : value;
    }

    /**
     * 在线组件校验结果
     *
     * @param errors   阻断原因
     * @param warnings 提示信息
     */
    private record OnlineCompCheck(List<String> errors, List<String> warnings) {
    }
}
