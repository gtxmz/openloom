package com.openloom.core.startup;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.domain.configSync.ConfigFreezeGuard;
import com.openloom.core.domain.configSync.SyncObjectKind;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dict.SysDictItemEntity;
import com.openloom.core.domain.config.SysConfigEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigEntity;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.UserEntity;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 启动初始化种子数据导入器：在 Solon {@code AppBeanLoadEndEvent}（表结构同步之后、所有 {@code @Init} 之前）
 * 按清单顺序逐表从 classpath 的 {@code seed/} 目录导入数据，按表分两种策略：
 * <ul>
 *   <li>{@link SeedMode#BASELINE}：按登记的自然键逐行补齐，已存在的行一律不更新，缺失的行插入，
 *       使存量库升级后自动获得新增的系统参数、菜单、系统内置字典等基线数据；</li>
 *   <li>{@link SeedMode#FRESH_ONLY}：仅当目标表不存在任何物理行（含已逻辑删除行）时整表导入，
 *       用于占位示例数据与整体不可移植的表。</li>
 * </ul>
 * <p>安全约束：仅允许写入白名单中的 15 张表；数据文件只从 classpath 读取；行内禁止指定 createBy/createIp；
 * 单文件大小与行数有上限；导入超管表或命中安全类参数前缀的系统参数时打印警告。导入按表事务执行，
 * 任一表失败都会整表回滚并阻断启动。</p>
 * <p>判存与补齐查询一律忽略租户过滤（启动期没有登录态）。逻辑删除行的口径由判存键性质决定：
 * 按主键判存时计入已删除行（否则插入同id撞主键），按业务自然键判存时只认有效行——自然键在库层无唯一约束，
 * 已删除的同名行不挡住补齐，代价是被用户删除的业务键基线行会在下次启动重新补齐。
 * 结构性引用（parentId/moduleId/businessId/modelId）在补齐前校验目标有效行存在，缺失则跳过该行并告警，不阻断启动。</p>
 * <p>正式区（{@code open-loom.config.freeze=true}）不导入属于配置同步清单的表：这些配置在正式区只读，
 * 唯一变更来源是测试区同步，启动期写入会被冻结守卫拒绝。</p>
 * <p>写入经各实体对应的 Service（实现 {@link ISeedImportService}）完成，不由本类直接写库：
 * 写后的缓存失效、权限缓存维护与事件广播由 Service 负责；白名单内每张表都必须有对应 Service 实现，
 * 缺失时启动即失败（机制约束，防止回退为直写）。</p>
 */
@XSlf4j
public final class SeedDataInitializer {
    /**
     * 种子数据目录（classpath 相对路径）
     */
    private static final String SEED_DIR = "seed/";
    /**
     * 种子数据清单文件（classpath 相对路径）
     */
    private static final String MANIFEST_PATH = SEED_DIR + "manifest.json";
    /**
     * 超级管理员表名（导入时额外告警）
     */
    private static final String ADMIN_TABLE = "sys_admin";
    /**
     * 清单中数据文件的合法文件名（不含路径分隔符，防止路径穿越）
     */
    private static final Pattern FILE_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+\\.json$");
    /**
     * 单个种子文件的大小上限（字节）
     */
    private static final int MAX_FILE_SIZE = 2 * 1024 * 1024;
    /**
     * 单个种子文件的行数上限
     */
    private static final int MAX_ROWS = 50_000;
    /**
     * 启动种子导入分布式锁的等待时长（秒）
     */
    private static final long SEED_LOCK_WAIT_SECONDS = 120L;
    /**
     * 启动种子导入分布式锁等待超时后的最大尝试次数：其他节点正在导入时只等待，不并发判存插入
     */
    private static final int SEED_LOCK_MAX_ATTEMPTS = 2;
    /**
     * 命中即告警的系统参数 key 前缀（安全类参数，种子默认值需复核）
     */
    private static final List<String> SENSITIVE_CONFIG_KEY_PREFIXES = List.of(
            "open-loom.login.", "open-loom.captcha.", "open-loom.ratelimit.", "open-loom.risk.", "open-loom.proxy.");
    /**
     * 允许导入的表名与种子表元数据映射（白名单，数据文件中的表名必须与其一致）
     */
    private static final Map<String, SeedTable> ALLOWED_TABLES = allowedTables();

    private SeedDataInitializer() {
    }

    /**
     * 按清单导入初始化种子数据
     *
     * @param context 应用上下文（事件发生时表结构已同步完成）
     */
    public static void seed(AppContext context) {
        if (!context.cfg().getBool(ConfigKey.SEED_ENABLED, false)) {
            log.info("启动种子数据导入已关闭（{}=false），跳过", ConfigKey.SEED_ENABLED);
            return;
        }
        var manifest = parseManifest(readResourceText(MANIFEST_PATH));
        if (manifest.files().isEmpty()) {
            log.warn("种子清单[{}]未声明任何数据文件，跳过导入", MANIFEST_PATH);
            return;
        }
        // 不能用 getBeansMapOfType：裸 @Component 的 bean 名为空串会被其过滤掉
        var importers = SeedImportSupport.index(context.getBeansOfType(ISeedImportService.class));
        for (var seed : ALLOWED_TABLES.values()) {
            SeedImportSupport.require(importers, seed.entity());
        }
        log.info("启动种子数据导入开始：清单[{}]，数据文件={}", MANIFEST_PATH, manifest.files().size());
        var lockService = context.getBean(ILockService.class);
        if (lockService == null) {
            runSeed(manifest, importers);
            return;
        }
        //多实例同时启动时串行化导入：锁内按库实时判存（missingRows 每次查库），后到节点判存后跳过已补齐的行，
        //避免两个节点同时判存为缺失而重复插入（自然键在库层无唯一约束，并发插入会写出重复基线数据）
        var entered = new AtomicBoolean(false);
        for (int attempt = 1; attempt <= SEED_LOCK_MAX_ATTEMPTS; attempt++) {
            try {
                lockService.tryLock(LockKey.SEED_INIT, "启动种子数据导入", SEED_LOCK_WAIT_SECONDS,
                        TimeUnit.SECONDS, () -> {
                            entered.set(true);
                            runSeed(manifest, importers);
                        });
                return;
            } catch (Throwable e) {
                if (entered.get()) {
                    //已进入锁内执行：锁内异常（含种子数据校验失败）直接向上传递，阻断启动
                    throw e instanceof RuntimeException runtime ? runtime
                            : new IllegalStateException("种子数据导入失败", e);
                }
                if (LockTimeoutException.isCausedBy(e)) {
                    log.warn("等待启动种子数据导入锁超时（第{}/{}次），其他节点可能正在导入种子数据",
                            attempt, SEED_LOCK_MAX_ATTEMPTS);
                    continue;
                }
                //锁服务不可用（无Redis/锁上下文缺失）：无法跨节点互斥，降级为本地执行（导入按库实时判存）
                log.warn("启动种子数据导入锁不可用，降级为本地执行：{}", e.getMessage());
                runSeed(manifest, importers);
                return;
            }
        }
        log.warn("未获取到启动种子数据导入锁，本次跳过导入（由已获锁节点完成种子数据补齐）");
    }

    /**
     * 执行种子导入流程：按清单顺序逐表导入
     *
     * @param manifest  种子数据清单
     * @param importers 实体类型 → 种子写入服务 的索引
     */
    private static void runSeed(Manifest manifest, Map<Class<?>, ISeedImportService> importers) {
        var start = System.currentTimeMillis();
        var tableCount = 0;
        var rowCount = 0;
        for (var fileName : manifest.files()) {
            var rows = seedTable(fileName, importers);
            if (rows > 0) {
                tableCount++;
                rowCount += rows;
            }
        }
        log.info("启动种子数据导入完成：导入表={}，导入行={}，耗时={}ms", tableCount, rowCount, System.currentTimeMillis() - start);
    }

    /**
     * 导入单个数据文件声明的表：基线表按自然键补齐缺失行，仅空库导入表在表非空时整表跳过
     *
     * @param fileName  清单中声明的文件名
     * @param importers 实体类型 → 种子写入服务 的索引
     * @return 实际导入的行数（无需导入时为 0）
     */
    private static int seedTable(String fileName, Map<Class<?>, ISeedImportService> importers) {
        var bytes = readResource(SEED_DIR + fileName);
        if (bytes.length > MAX_FILE_SIZE) {
            throw new IllegalStateException("种子文件[" + fileName + "]超过大小上限 " + MAX_FILE_SIZE + " 字节");
        }
        var tableFile = parseTableFile(new String(bytes, StandardCharsets.UTF_8), fileName);
        var seed = requireAllowedTable(tableFile.table(), tableFile.entity(), fileName);
        var entityClass = seed.entity();
        if (skipOnFrozen(ConfigFreezeGuard.isFrozen(), entityClass)) {
            log.info("种子数据：表[{}]属于配置同步对象[{}]，正式区配置已冻结（只能由测试区同步写入），跳过（文件={}）",
                    tableFile.table(), SyncObjectKind.of(entityClass).getLabel(), fileName);
            return 0;
        }
        var db = DbUtils.getEasyEntityQuery();
        if (seed.mode() == SeedMode.FRESH_ONLY && hasPhysicalData(db, entityClass)) {
            log.info("种子数据：表[{}]已有数据且仅支持空库导入，跳过（文件={}）", tableFile.table(), fileName);
            return 0;
        }
        if (tableFile.rows().isEmpty()) {
            log.info("种子数据：表[{}]未声明任何行，跳过（文件={}）", tableFile.table(), fileName);
            return 0;
        }
        var entities = toEntities(tableFile, entityClass, fileName);
        if (seed.mode() == SeedMode.BASELINE && byPrimaryKey(seed.naturalKey())) {
            assertExplicitIds(entities, tableFile.table(), fileName);
        }
        var pending = seed.mode() == SeedMode.BASELINE ? missingRows(db, seed, entities, fileName) : entities;
        if (pending.isEmpty()) {
            log.info("种子数据：表[{}]种子 {} 行均已存在，无需补齐（文件={}）",
                    tableFile.table(), entities.size(), fileName);
            return 0;
        }
        var start = System.currentTimeMillis();
        var importer = SeedImportSupport.require(importers, entityClass);
        try (var transaction = DbUtils.beginTransaction()) {
            importer.importSeed(entityClass, pending);
            transaction.commit();
        } catch (RuntimeException e) {
            throw new IllegalStateException("种子数据导入失败：文件[" + fileName + "] 表[" + tableFile.table() + "]：" + e.getMessage(), e);
        }
        log.info("种子数据：表[{}]导入 {} 行（种子共 {} 行），耗时={}ms（文件={}）",
                tableFile.table(), pending.size(), entities.size(), System.currentTimeMillis() - start, fileName);
        return pending.size();
    }

    /**
     * 解析清单：文件顺序即导入顺序
     *
     * @param json 清单 JSON 文本
     * @return 清单内容
     */
    static Manifest parseManifest(String json) {
        var root = asObject(JsonUtils.deserialize(json), "种子清单[" + MANIFEST_PATH + "]根节点");
        var files = new ArrayList<String>();
        if (root.get("files") instanceof List<?> filesRaw) {
            for (var item : filesRaw) {
                var fileName = item == null ? null : String.valueOf(item);
                if (StringUtils.isEmpty(fileName)) {
                    throw new IllegalStateException("种子清单[" + MANIFEST_PATH + "]的 files 中存在空文件名");
                }
                if (!FILE_NAME_PATTERN.matcher(fileName).matches()) {
                    throw new IllegalStateException("种子清单中的文件名不合法（仅允许字母、数字、下划线、中横线并以 .json 结尾）：" + fileName);
                }
                files.add(fileName);
            }
        }
        var descriptionRaw = root.get("description");
        var description = descriptionRaw == null ? null : String.valueOf(descriptionRaw);
        return new Manifest(description, Collections.unmodifiableList(files));
    }

    /**
     * 解析单表数据文件
     *
     * @param json     数据文件 JSON 文本
     * @param fileName 文件名（用于错误提示）
     * @return 单表数据文件内容
     */
    static TableFile parseTableFile(String json, String fileName) {
        var root = asObject(JsonUtils.deserialize(json), "种子文件[" + fileName + "]根节点");
        var table = readString(root, "table");
        if (StringUtils.isEmpty(table)) {
            throw new IllegalStateException("种子文件[" + fileName + "]缺少 table 声明");
        }
        var rows = new ArrayList<Map<String, Object>>();
        if (root.get("rows") instanceof List<?> rowsRaw) {
            for (var item : rowsRaw) {
                rows.add(asObject(item, "种子文件[" + fileName + "]的 rows 元素"));
            }
        }
        if (rows.size() > MAX_ROWS) {
            throw new IllegalStateException("种子文件[" + fileName + "]行数 " + rows.size() + " 超过上限 " + MAX_ROWS);
        }
        return new TableFile(table, readString(root, "entity"), readString(root, "description"), Collections.unmodifiableList(rows));
    }

    /**
     * 校验表是否在白名单内，并返回其对应的实体类型
     *
     * @param table    数据文件声明的表名
     * @param entity   数据文件声明的实体全类名（可为空）
     * @param fileName 文件名（用于错误提示）
     * @return 表对应的实体类型
     */
    static Class<?> requireAllowedEntity(String table, String entity, String fileName) {
        return requireAllowedTable(table, entity, fileName).entity();
    }

    /**
     * 校验表是否在白名单内并返回种子表元数据；基线补齐策略必须已登记自然键，否则启动即失败
     *
     * @param table    数据文件声明的表名
     * @param entity   数据文件声明的实体全类名（可为空）
     * @param fileName 文件名（用于错误提示）
     * @return 种子表元数据
     */
    static SeedTable requireAllowedTable(String table, String entity, String fileName) {
        var seed = ALLOWED_TABLES.get(table);
        if (seed == null) {
            throw new IllegalStateException("种子文件[" + fileName + "]声明的表[" + table
                    + "]不在允许导入的白名单内，允许的表：" + ALLOWED_TABLES.keySet());
        }
        if (StringUtils.isNotEmpty(entity) && !seed.entity().getName().equals(entity)) {
            throw new IllegalStateException("种子文件[" + fileName + "]声明的实体[" + entity
                    + "]与表[" + table + "]对应的实体[" + seed.entity().getName() + "]不一致");
        }
        if (seed.mode() == SeedMode.BASELINE && seed.naturalKey().isEmpty()) {
            throw new IllegalStateException("种子表[" + table + "]为基线补齐策略但未登记自然键，无法判存");
        }
        return seed;
    }

    /**
     * 判断种子表是否因正式区冻结而跳过导入
     *
     * @param frozen      当前部署是否处于配置冻结（正式区）
     * @param entityClass 种子表对应的实体类型
     * @return 冻结且该实体属于配置同步清单时返回 true
     */
    static boolean skipOnFrozen(boolean frozen, Class<?> entityClass) {
        return frozen && SyncObjectKind.of(entityClass) != null;
    }

    /**
     * 判断系统参数 key 是否命中安全类参数前缀（命中时导入需告警）
     *
     * @param key 参数 key
     * @return 是否命中
     */
    static boolean isSensitiveConfigKey(String key) {
        if (StringUtils.isEmpty(key)) {
            return false;
        }
        for (var prefix : SENSITIVE_CONFIG_KEY_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 将数据文件中的全部行转换为实体对象
     *
     * @param tableFile   单表数据文件内容
     * @param entityClass 实体类型
     * @param fileName    文件名（用于错误提示）
     * @return 实体对象列表
     */
    static List<Object> toEntities(TableFile tableFile, Class<?> entityClass, String fileName) {
        var rows = tableFile.rows();
        var entities = new ArrayList<>(rows.size());
        for (var index = 0; index < rows.size(); index++) {
            var rowNo = index + 1;
            try {
                entities.add(toEntity(tableFile, entityClass, rows.get(index), rowNo));
            } catch (RuntimeException e) {
                throw new IllegalStateException("种子数据导入失败：文件[" + fileName + "] 表[" + tableFile.table()
                        + "] 第" + rowNo + "行：" + e.getMessage(), e);
            }
        }
        return entities;
    }

    /**
     * 将单行 JSON 转换为实体对象，并做必要的安全与完整性校验
     *
     * @param tableFile   单表数据文件内容
     * @param entityClass 实体类型
     * @param row         行节点
     * @param rowNo       行号（从 1 开始）
     * @return 实体对象
     */
    static Object toEntity(TableFile tableFile, Class<?> entityClass, Map<String, Object> row, int rowNo) {
        return toEntity(tableFile, entityClass, row, rowNo, isDevEnv());
    }

    /**
     * 将单行 JSON 转换为实体对象，可显式指定是否按 dev 环境处理（便于单测覆盖两种分支）
     *
     * @param devEnv 是否按 dev 环境处理：为 true 时 sys_admin 的 mustChangePwd 强制为 false
     */
    static Object toEntity(TableFile tableFile, Class<?> entityClass, Map<String, Object> row, int rowNo, boolean devEnv) {
        if (row == null) {
            throw new IllegalArgumentException("行内容必须是 JSON 对象");
        }
        // 禁止种子指定创建人/创建IP，避免伪造审计信息
        row.remove("createBy");
        row.remove("createIp");
        var bean = JsonUtils.deserialize(JsonUtils.serialize(row), entityClass);
        switch (bean) {
            case null -> throw new IllegalArgumentException("行内容为空");
            case Entity entity -> {
                // 审计列被跳过填充，创建时间由种子导入器补齐，避免非空列写入失败
                if (entity.getCreateTime() == null) {
                    entity.setCreateTime(LocalDateTime.now());
                }
            }
            case UserEntity userEntity -> {
                // 非审计实体不经过主键拦截器托管，主键不会自动生成，因此必须显式指定
                if (userEntity.getId() == null) {
                    throw new IllegalArgumentException("非审计实体必须显式指定 id");
                }
            }
            default -> throw new IllegalArgumentException("实体类型不被支持：" + entityClass.getName());
        }
        if (bean instanceof CompEntity compEntity && compEntity.getCompId() == null) {
            throw new IllegalArgumentException("多租户实体必须显式指定 compId");
        }
        if (bean instanceof SysAdminEntity adminEntity && devEnv) {
            // dev 环境初始化时强制取消改密，避免本地联调反复改密；其他环境沿用种子文件中的值
            adminEntity.setMustChangePwd(false);
        }
        if (ADMIN_TABLE.equals(tableFile.table())) {
            log.warn("【种子数据】正在向超级管理员表 sys_admin 导入第{}行，请确认种子文件中的账号与密码密文来源可信", rowNo);
        }
        if (bean instanceof SysConfigEntity configEntity && isSensitiveConfigKey(configEntity.getKey())) {
            log.warn("【种子数据】sys_config 第{}行 key={} 命中安全类参数前缀，请确认该默认值符合部署安全要求",
                    rowNo, configEntity.getKey());
        }
        return bean;
    }

    /**
     * 当前是否为开发环境（{@code solon.env=dev}）
     *
     * @return 开发环境返回 true
     */
    static boolean isDevEnv() {
        // 纯单测环境没有 Solon 应用上下文，cfg() 为 null，按非 dev 处理
        var cfg = Solon.cfg();
        return cfg != null && "dev".equals(cfg.getProperty(ConfigKey.SOLON_ENV));
    }

    /**
     * 表内是否已有任何物理行（含已逻辑删除行），仅用于仅空库导入策略的整表判存
     *
     * @param db          查询客户端
     * @param entityClass 实体类型
     * @return 是否已有数据
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean hasPhysicalData(EasyEntityQuery db, Class<?> entityClass) {
        EntityQueryable<?, ?> queryable = db.queryable((Class) entityClass);
        var config = Map.of(EasyQueryConfigType.IGNORE_DELETED, true, EasyQueryConfigType.IGNORE_COMP, true);
        return !queryable.configure(c -> c.setConfigureArgument(config)).limit(0, 1).toList().isEmpty();
    }

    /**
     * 基线表的待补齐行：先按自然键剔除库中已存在与种子内自身重复的行，再剔除结构性引用悬空的行
     *
     * @param db       查询客户端
     * @param seed     种子表元数据
     * @param entities 种子行实体
     * @param fileName 文件名（用于告警定位）
     * @return 需要插入的行
     */
    private static List<Object> missingRows(EasyEntityQuery db, SeedTable seed, List<Object> entities, String fileName) {
        var candidates = filterMissing(entities, seed.naturalKey(), existingKeys(db, seed));
        if (candidates.isEmpty()) {
            return List.of();
        }
        var existingIds = referenceIds(db, seed, candidates);
        var pending = new ArrayList<>();
        for (var row : candidates) {
            var dangling = danglingReferences(row, seed.references(), existingIds);
            if (dangling.isEmpty()) {
                pending.add(row);
            } else {
                log.warn("种子数据：表[{}]自然键{}的行因结构性引用缺失被跳过：{}（文件={}）",
                        seed.entity().getSimpleName(), naturalKeyOf(row, seed.naturalKey()), dangling, fileName);
            }
        }
        return pending;
    }

    /**
     * 按自然键筛出库中尚不存在的行；种子内自身重复的键只保留第一条，避免同批插入撞键
     *
     * @param entities     种子行实体
     * @param keyFields    自然键属性名
     * @param existingKeys 库中已存在的自然键集合
     * @return 待补齐的候选行
     */
    static List<Object> filterMissing(List<Object> entities, List<String> keyFields, Set<List<Object>> existingKeys) {
        var candidates = new ArrayList<>();
        var seen = new HashSet<List<Object>>();
        for (var row : entities) {
            var key = naturalKeyOf(row, keyFields);
            if (existingKeys.contains(key) || !seen.add(key)) {
                continue;
            }
            candidates.add(row);
        }
        return candidates;
    }

    /**
     * 读取行的自然键值（按登记顺序，值可为 null）
     *
     * @param row       行实体
     * @param keyFields 自然键属性名
     * @return 自然键值列表
     */
    static List<Object> naturalKeyOf(Object row, List<String> keyFields) {
        var key = new ArrayList<>(keyFields.size());
        for (var field : keyFields) {
            key.add(readProperty(row, field));
        }
        return key;
    }

    /**
     * 校验主键判存的种子表每行都显式指定了主键：主键为空的种子行在判存去重时会被折叠成同一个键，
     * 只有第一行能导入，其余行每次启动都被静默丢弃
     *
     * @param entities 种子行实体
     * @param table    表名（用于错误提示）
     * @param fileName 文件名（用于错误提示）
     */
    private static void assertExplicitIds(List<Object> entities, String table, String fileName) {
        for (var i = 0; i < entities.size(); i++) {
            if (naturalKeyOf(entities.get(i), List.of("id")).getFirst() == null) {
                throw new IllegalStateException("种子数据：表[" + table + "]按主键判存，第" + (i + 1)
                        + "行未指定 id（文件=" + fileName + "），空 id 会在判存去重时被折叠丢弃");
            }
        }
    }

    /**
     * 找出行中指向不存在目标行的结构性引用（值为空的引用视为未使用，不参与校验）
     *
     * @param row         行实体
     * @param references  结构性引用：属性名 → 目标实体类型
     * @param existingIds 各目标实体已存在的id集合
     * @return 悬空引用描述，全部闭合时为空列表
     */
    static List<String> danglingReferences(Object row, Map<String, Class<?>> references,
                                           Map<Class<?>, Set<Object>> existingIds) {
        var dangling = new ArrayList<String>();
        for (var entry : references.entrySet()) {
            var value = readProperty(row, entry.getKey());
            if (value == null) {
                continue;
            }
            if (!existingIds.getOrDefault(entry.getValue(), Set.of()).contains(value)) {
                dangling.add(entry.getKey() + "=" + value + "→" + entry.getValue().getSimpleName());
            }
        }
        return dangling;
    }

    /**
     * 查询库中该表已存在的自然键集合：按主键判存时含已逻辑删除行（避免插入撞主键），
     * 按业务自然键判存时只认有效行（已删除的同名行不挡住补齐，详见 {@link #byPrimaryKey}）
     *
     * @param db   查询客户端
     * @param seed 种子表元数据
     * @return 已存在的自然键集合
     */
    private static Set<List<Object>> existingKeys(EasyEntityQuery db, SeedTable seed) {
        var keys = new HashSet<List<Object>>();
        for (var row : queryRows(db, seed.entity(), byPrimaryKey(seed.naturalKey()))) {
            keys.add(naturalKeyOf(row, seed.naturalKey()));
        }
        return keys;
    }

    /**
     * 收集结构性引用目标表有效行的id；自引用（如菜单parentId）可能指向同批待插入的父行，一并计入。
     * 已逻辑删除的目标行不计入：父行在业务上不可见时补齐子行会产生挂不上树的孤儿
     *
     * @param db         查询客户端
     * @param seed       种子表元数据
     * @param candidates 待补齐的候选行
     * @return 目标实体类型 → 已存在id集合
     */
    private static Map<Class<?>, Set<Object>> referenceIds(EasyEntityQuery db, SeedTable seed, List<Object> candidates) {
        var ids = new HashMap<Class<?>, Set<Object>>();
        for (var target : new HashSet<>(seed.references().values())) {
            var targetIds = new HashSet<>();
            for (var row : queryRows(db, target, false)) {
                targetIds.add(readProperty(row, "id"));
            }
            ids.put(target, targetIds);
        }
        var selfIds = ids.get(seed.entity());
        if (selfIds != null) {
            for (var row : candidates) {
                selfIds.add(readProperty(row, "id"));
            }
        }
        return ids;
    }

    /**
     * 查询表的行：一律忽略租户过滤（启动期无登录态，租户实体会因取不到compId而报错），
     * 逻辑删除行是否参与由调用方按判存语义决定
     *
     * @param db             查询客户端
     * @param entityClass    实体类型
     * @param includeDeleted 是否包含已逻辑删除行
     * @return 查询到的行
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static List<Object> queryRows(EasyEntityQuery db, Class<?> entityClass, boolean includeDeleted) {
        EntityQueryable<?, ?> queryable = db.queryable((Class) entityClass);
        var config = includeDeleted
                ? Map.of(EasyQueryConfigType.IGNORE_DELETED, true, EasyQueryConfigType.IGNORE_COMP, true)
                : Map.of(EasyQueryConfigType.IGNORE_COMP, true);
        return (List<Object>) queryable.configure(c -> c.setConfigureArgument(config)).toList();
    }

    /**
     * 判存键是否为主键：主键判存必须把已逻辑删除行计入，否则插入同id会撞主键导致启动失败；
     * 业务自然键判存只认有效行——自然键在库层无唯一约束（允许已删除的同名行与有效行共存），
     * 已删除行在业务上不可见，不构成"已存在"，补齐的新行取新雪花id与之共存
     *
     * @param naturalKey 登记的自然键属性名
     * @return 是否按主键判存
     */
    static boolean byPrimaryKey(List<String> naturalKey) {
        return naturalKey.size() == 1 && "id".equals(naturalKey.getFirst());
    }

    /**
     * 按属性名读取实体值（自然键与引用字段均为非布尔属性，统一走 getter）
     *
     * @param row      行实体
     * @param property 属性名
     * @return 属性值
     */
    private static Object readProperty(Object row, String property) {
        var suffix = Character.toUpperCase(property.charAt(0)) + property.substring(1);
        try {
            return row.getClass().getMethod("get" + suffix).invoke(row);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("读取种子行属性[" + property + "]失败：" + e.getMessage(), e);
        }
    }

    /**
     * 读取 classpath 资源的文本内容
     *
     * @param path classpath 相对路径
     * @return 文本内容
     */
    static String readResourceText(String path) {
        return new String(readResource(path), StandardCharsets.UTF_8);
    }

    /**
     * 读取 classpath 资源的字节内容
     *
     * @param path classpath 相对路径
     * @return 字节内容
     */
    private static byte[] readResource(String path) {
        try (InputStream in = SeedDataInitializer.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("种子数据资源不存在：" + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("读取种子数据资源失败：" + path, e);
        }
    }

    /**
     * 读取 JSON 对象中的字符串字段
     *
     * @param root JSON 根节点
     * @param name 字段名
     * @return 字段值，缺失或为 null 时返回 null
     */
    private static String readString(Map<String, Object> root, String name) {
        var value = root.get(name);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 将 JSON 值与期望类型校验后强转为对象映射
     *
     * @param value 待校验的 JSON 值
     * @param what  出错时的位置描述
     * @return 键值映射
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value, String what) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException(what + "必须是 JSON 对象");
        }
        return (Map<String, Object>) map;
    }

    /**
     * 构建允许导入的表名与种子表元数据映射：自然键、导入策略与结构性引用在此一处登记。
     * <p>策略判定依据：占位示例数据与多租户表只能空库导入——种子行的 compId 硬指示例企业，
     * 跨库不可移植，若按 compId+code 判存会在存量库永远判为缺失并反复插入示例租户的数据。
     * 系统内置字典例外：按 compId+code（字典项按 dictId+value）基线补齐，存量库升级后自动获得新增内置字典，
     * 已存在行不更新；种子行的 compId 仍指向示例企业，目标企业不存在时由结构性引用守卫跳过并告警。</p>
     *
     * @return 只读映射
     */
    private static Map<String, SeedTable> allowedTables() {
        var map = new LinkedHashMap<String, SeedTable>();
        // 占位示例：种子说明明确要求替换后才可用于生产
        map.put("sys_comp", freshOnly(SysCompEntity.class));
        map.put("sys_config", baseline(SysConfigEntity.class, List.of("key"), Map.of()));
        // 动态页面：id 被菜单 dynamicPageId 引用，按主键判存（含已删除行，删掉的页面不复活）
        map.put("sys_dynamic_page", baseline(SysDynamicPageEntity.class, List.of("id"), Map.of()));
        // 菜单：种子125行全部显式指定id，按主键判存（含已删除行，删掉的菜单不复活），界面改名不会被误判为缺失
        map.put("sys_menu", baseline(SysMenuEntity.class, List.of("id"),
                Map.of("parentId", SysMenuEntity.class)));
        map.put("sys_biz_module", baseline(SysBizModuleEntity.class, List.of("name"), Map.of()));
        map.put("sys_business", baseline(SysBusinessEntity.class, List.of("name"),
                Map.of("moduleId", SysBizModuleEntity.class)));
        map.put("sys_dict", baseline(SysDictEntity.class, List.of("compId", "code"),
                Map.of("compId", SysCompEntity.class)));
        // 字典项按 dictId+value 判存；dictId 硬引用字典的固定 id，字典缺失时跳过该行并告警
        map.put("sys_dict_item", baseline(SysDictItemEntity.class, List.of("dictId", "value"),
                Map.of("dictId", SysDictEntity.class)));
        map.put("sys_biz_data_model", baseline(SysBizDataModelEntity.class, List.of("code"),
                Map.of("businessId", SysBusinessEntity.class)));
        map.put("sys_biz_data_model_field", baseline(SysBizDataModelFieldEntity.class, List.of("modelId", "fieldKey"),
                Map.of("modelId", SysBizDataModelEntity.class)));
        map.put("sys_api_client", freshOnly(SysApiClientEntity.class));
        // clientId 硬引用示例客户端的id，存量库无法闭合该引用
        map.put("sys_api_config", freshOnly(SysApiConfigEntity.class));
        map.put("sys_task", baseline(SysTaskEntity.class, List.of("name"), Map.of()));
        // dbTypeName 业务上唯一，库层不建唯一索引（已删除的同名行与有效行共存），故只按有效行判存
        map.put("sys_dynamic_datasource_config", baseline(SysDynamicDataSourceConfigEntity.class,
                List.of("dbTypeName"), Map.of()));
        // 占位示例：种子说明明确禁止直接用于生产
        map.put("sys_admin", freshOnly(SysAdminEntity.class));
        return Collections.unmodifiableMap(map);
    }

    /**
     * 登记按自然键逐行补齐的基线表
     *
     * @param entity     实体类型
     * @param naturalKey 自然键属性名
     * @param references 结构性引用：属性名 → 目标实体类型
     * @return 种子表元数据
     */
    private static SeedTable baseline(Class<?> entity, List<String> naturalKey, Map<String, Class<?>> references) {
        return new SeedTable(entity, SeedMode.BASELINE, naturalKey, references);
    }

    /**
     * 登记仅空库导入的表（占位示例数据与租户id不可移植的多租户表）
     *
     * @param entity 实体类型
     * @return 种子表元数据
     */
    private static SeedTable freshOnly(Class<?> entity) {
        return new SeedTable(entity, SeedMode.FRESH_ONLY, List.of(), Map.of());
    }

    /**
     * 种子数据清单
     *
     * @param description 清单说明
     * @param files       数据文件名列表（顺序即导入顺序）
     */
    record Manifest(String description, List<String> files) {
    }

    /**
     * 单表数据文件
     *
     * @param table       表名
     * @param entity      实体全类名
     * @param description 文件说明
     * @param rows        行数据节点列表
     */
    record TableFile(String table, String entity, String description, List<Map<String, Object>> rows) {
    }

    /**
     * 种子表的导入策略
     */
    enum SeedMode {
        /**
         * 系统基线：按自然键逐行补齐，已存在的行不更新，缺失的行插入，存量库升级后自动获得新增基线数据
         */
        BASELINE,
        /**
         * 仅空库导入：整表无任何物理行时才导入，用于占位示例数据与租户id不可移植的多租户表
         */
        FRESH_ONLY
    }

    /**
     * 种子表元数据
     *
     * @param entity     实体类型
     * @param mode       导入策略
     * @param naturalKey 自然键属性名（基线补齐策略必填，仅空库导入策略为空）
     * @param references 结构性引用：属性名 → 目标实体类型，补齐前校验目标行存在，缺失则跳过该行
     */
    record SeedTable(Class<?> entity, SeedMode mode, List<String> naturalKey, Map<String, Class<?>> references) {
    }
}
