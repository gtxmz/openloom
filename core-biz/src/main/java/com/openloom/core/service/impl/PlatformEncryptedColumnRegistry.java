package com.openloom.core.service.impl;

import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.openloom.common.index.EncryptedColumnSpec;
import com.openloom.common.index.EntityIndexProvider;
import com.openloom.common.index.EntityIndexRegistry;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PlatformEncryptedColumn;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 平台加密列白名单注册表：汇聚全部平台实体上标注 @Encryption 的列（字段级加密存储与实体注解加密同源的列），
 * 供系统表/视图模型的字段加密配置判定——命中列放行与实体策略同源的加密方式、导入/刷新时自动播种加密标记。
 * <p>数据来源：运行期经 {@link EntityIndexRegistry} 聚合各模块编译期由 openloom-apt 生成的加密列描述
 * （openloom-core 及接入处理器的业务模块），并为无显式列名的条目套用 easy-query 配置的 NameConversion；
 * 同时合并 easy-query 已加载实体元数据——仅对编译期未覆盖的实体按原反射口径解析。
 * 未发现任何 provider（单测或全部模块未接入）时回退 openloom-core 的 {@link PlatformEntityIndex} 旧常量。
 * 描述引用的实体类当前不可加载时忽略（编译期已按源文件存在性清理，这里兜底陈旧构建产物）；
 * 任一 provider 的描述清单被标记为不完整时按实体名并集全量加载回退，避免增量编译产物导致白名单缺列；
 * 全部完整时跳过实体存在性校验（C6）。业务插件后注册 provider 后按索引版本号懒刷新快照。</p>
 */
@Component
@XSlf4j
public class PlatformEncryptedColumnRegistry {

    /**
     * 白名单快照：表名.列名（小写归一）→ 加密列条目（方式 + 实体声明明文长）；null 表示尚未构建成功（首次查询懒构建）
     */
    private volatile Map<String, PlatformEncryptedColumn> whitelist;

    /**
     * 白名单快照对应的索引版本号：索引注册表版本变化时下次查询重建
     */
    private volatile long builtRevision;

    /**
     * 启动时先刷新编译期索引注册表再构建白名单快照；失败仅告警不影响启动，首次查询时懒构建兜底重试
     */
    @Init
    public void init() {
        EntityIndexRegistry.reload();
        try {
            whitelist = build();
            builtRevision = EntityIndexRegistry.revision();
            log.info("平台加密列白名单构建完成，共 {} 列", whitelist.size());
        } catch (Throwable e) {
            log.warn("平台加密列白名单启动构建失败，将在首次查询时重试", e);
        }
    }

    /**
     * 查询「表+列」命中的平台加密列方式（大小写不敏感）
     *
     * @param table  物理表名，可为 null
     * @param column 物理列名，可为 null
     * @return 实体字段对应的加密方式（AES/TOKEN）；未命中或参数为空时返回 null
     */
    @Nullable
    public EncryptType platformEncryptType(@Nullable String table, @Nullable String column) {
        var entry = platformEncryptedColumn(table, column);
        return entry == null ? null : entry.encryptType();
    }

    /**
     * 查询「表+列」命中的平台加密列条目（加密方式 + 实体声明的明文长度，大小写不敏感）
     *
     * @param table  物理表名，可为 null
     * @param column 物理列名，可为 null
     * @return 实体字段对应的加密列条目；未命中或参数为空时返回 null
     */
    @Nullable
    public PlatformEncryptedColumn platformEncryptedColumn(@Nullable String table, @Nullable String column) {
        if (StringUtils.isEmpty(table) || StringUtils.isEmpty(column)) {
            return null;
        }
        return snapshot().get(key(table, column));
    }

    /**
     * 获取白名单快照：首次查询懒构建；索引注册表版本变化（业务插件后注册 provider）时同步重建，
     * 重建失败保留既有快照；无既有快照且构建失败时缓存空表，避免每次查询重复构建
     *
     * @return 白名单快照
     */
    private Map<String, PlatformEncryptedColumn> snapshot() {
        var map = whitelist;
        if (map != null && builtRevision == EntityIndexRegistry.revision()) {
            return map;
        }
        synchronized (this) {
            map = whitelist;
            var revision = EntityIndexRegistry.revision();
            if (map != null && builtRevision == revision) {
                return map;
            }
            try {
                var rebuilt = build();
                whitelist = rebuilt;
                builtRevision = EntityIndexRegistry.revision();
                log.info("平台加密列白名单刷新完成，共 {} 列", rebuilt.size());
                return rebuilt;
            } catch (Throwable e) {
                if (map != null) {
                    log.warn("平台加密列白名单刷新失败，沿用既有快照（{} 列）", map.size(), e);
                    return map;
                }
                log.error("平台加密列白名单懒构建失败（本次启动不再重试，命中判定按未命中处理）", e);
                whitelist = Map.of();
                builtRevision = EntityIndexRegistry.revision();
                return whitelist;
            }
        }
    }

    /**
     * 构建白名单快照：索引 provider 聚合描述 + easy-query 已加载实体元数据兜底
     *
     * @return 不可变白名单映射
     */
    private static Map<String, PlatformEncryptedColumn> build() {
        var db = DbUtils.getEasyEntityQuery();
        var nameConversion = db.getRuntimeContext().getService(NameConversion.class);
        var loadedEntities = new ArrayList<Class<?>>();
        try {
            for (var metadata : db.getRuntimeContext().getEntityMetadataManager().getAllLoadedEntityMetadata()) {
                if (metadata.getEntityClass() != null) {
                    loadedEntities.add(metadata.getEntityClass());
                }
            }
        } catch (Throwable e) {
            log.warn("平台加密列白名单读取 easy-query 已加载实体失败（不影响编译期描述装配）", e);
        }
        return build(nameConversion, EntityIndexRegistry.providers(), loadedEntities);
    }

    /**
     * 聚合 provider 描述并构建白名单快照（生产路径与单测共用）：无 provider 时回退 openloom-core 旧常量；
     * 任一 provider 描述不完整时按实体名并集反射加载兜底；全部完整时跳过实体存在性校验（C6）
     *
     * @param nameConversion   列名解析用的命名转换实现，可为 null
     * @param providers        索引 provider 清单
     * @param loadedEntities   easy-query 已加载实体（编译期未覆盖的实体按原反射口径补充）
     * @return 不可变白名单映射
     */
    static Map<String, PlatformEncryptedColumn> build(@Nullable NameConversion nameConversion,
                                                      Collection<EntityIndexProvider> providers,
                                                      Collection<Class<?>> loadedEntities) {
        Collection<PlatformEntityIndex.EncryptedColumn> columns;
        Collection<String> entityNames;
        boolean complete;
        if (providers.isEmpty()) {
            columns = PlatformEntityIndex.ENCRYPTED_COLUMNS;
            entityNames = PlatformEntityIndex.ENTITY_NAMES;
            complete = PlatformEntityIndex.ENCRYPTED_COLUMNS_COMPLETE;
        } else {
            var mergedColumns = new ArrayList<PlatformEntityIndex.EncryptedColumn>();
            var mergedNames = new TreeSet<String>();
            complete = true;
            for (var provider : providers) {
                complete &= provider.encryptedColumnsComplete();
                mergedNames.addAll(provider.entityNames());
                for (var spec : provider.encryptedColumns()) {
                    var encryptType = encryptTypeOf(spec);
                    if (encryptType != null) {
                        mergedColumns.add(new PlatformEntityIndex.EncryptedColumn(spec.entityName(), spec.tableName(),
                                spec.fieldName(), spec.explicitColumnName(), encryptType, spec.plainLength()));
                    }
                }
            }
            columns = mergedColumns;
            entityNames = mergedNames;
        }
        var fallbackEntities = new ArrayList<Class<?>>();
        //任一 provider 描述不完整（增量编译未刷新全部实体/生成产物陈旧）：退回实体名并集全量加载口径，避免白名单缺列
        if (!complete && !entityNames.isEmpty()) {
            log.warn("平台加密列编译期描述未覆盖全部实体，回退按实体索引全量加载解析（建议 clean 构建刷新索引）");
            for (String name : entityNames) {
                try {
                    fallbackEntities.add(Class.forName(name, false, PlatformEncryptedColumnRegistry.class.getClassLoader()));
                } catch (ClassNotFoundException | LinkageError | SecurityException e) {
                    log.warn("平台加密列实体索引条目[{}]无法加载，已忽略", name);
                }
            }
        }
        fallbackEntities.addAll(loadedEntities);
        log.info("平台加密列描述装配：索引 provider {} 个，描述 {} 条，描述完整={}，兜底实体 {} 个",
                providers.size(), columns.size(), complete, fallbackEntities.size());
        return buildWhitelist(nameConversion, columns, fallbackEntities, !complete);
    }

    /**
     * 将索引描述中的加密方式字符串映射为运行期枚举；未知值忽略（与运行期 fail-safe 口径一致）
     *
     * @param spec 编译期加密列描述
     * @return 加密方式；无法映射返回 null
     */
    @Nullable
    private static EncryptType encryptTypeOf(EncryptedColumnSpec spec) {
        var value = spec.encryptType();
        if ("AES".equals(value)) {
            return EncryptType.AES;
        }
        if ("TOKEN".equals(value)) {
            return EncryptType.TOKEN;
        }
        log.warn("平台加密列描述[{}.{}]加密方式[{}]未知，已忽略", spec.entityName(), spec.fieldName(), value);
        return null;
    }

    /**
     * 由编译期加密列描述构建白名单映射（无运行期兜底实体，供单测；生产路径走 {@link #build()}）
     *
     * @param nameConversion 列名解析用的命名转换实现，可为 null（null 时无显式列名的条目使用字段名）
     * @param columns        编译期加密列描述
     * @return 不可变白名单映射（表名.列名 小写归一 → 加密列条目）
     */
    static Map<String, PlatformEncryptedColumn> buildWhitelist(@Nullable NameConversion nameConversion,
                                                               Collection<PlatformEntityIndex.EncryptedColumn> columns) {
        return buildWhitelist(nameConversion, columns, List.of());
    }

    /**
     * 由编译期描述与运行期兜底实体构建白名单映射（默认校验描述引用的实体类可加载）
     *
     * @param nameConversion   列名解析用的命名转换实现，可为 null（null 时无显式列名的条目使用字段名）
     * @param columns          编译期加密列描述
     * @param fallbackEntities 运行期兜底实体类（easy-query 已加载实体）
     * @return 不可变白名单映射（表名.列名 小写归一 → 加密列条目）
     */
    static Map<String, PlatformEncryptedColumn> buildWhitelist(@Nullable NameConversion nameConversion,
                                                               Collection<PlatformEntityIndex.EncryptedColumn> columns,
                                                               Collection<Class<?>> fallbackEntities) {
        return buildWhitelist(nameConversion, columns, fallbackEntities, true);
    }

    /**
     * 由编译期描述与运行期兜底实体构建白名单映射：描述完整时跳过实体类存在性校验（C6）；
     * 兜底实体仅处理编译期未覆盖的实体类（与原 easy-query 已加载实体合并口径一致）
     *
     * @param nameConversion   列名解析用的命名转换实现，可为 null（null 时无显式列名的条目使用字段名）
     * @param columns          编译期加密列描述
     * @param fallbackEntities 运行期兜底实体类（easy-query 已加载实体）
     * @param checkPresence    是否校验描述引用的实体类可加载
     * @return 不可变白名单映射（表名.列名 小写归一 → 加密列条目）
     */
    static Map<String, PlatformEncryptedColumn> buildWhitelist(@Nullable NameConversion nameConversion,
                                                               Collection<PlatformEntityIndex.EncryptedColumn> columns,
                                                               Collection<Class<?>> fallbackEntities,
                                                               boolean checkPresence) {
        var map = new LinkedHashMap<String, PlatformEncryptedColumn>(Math.max(1, columns.size() * 2));
        var covered = new HashSet<String>();
        var presence = new HashMap<String, Boolean>();
        var dead = 0;
        for (var column : columns) {
            covered.add(column.entityName());
            if (checkPresence && !presence.computeIfAbsent(column.entityName(),
                    PlatformEncryptedColumnRegistry::entityClassPresent)) {
                dead++;
                continue;
            }
            var columnName = StringUtils.isNotEmpty(column.explicitColumnName())
                    ? column.explicitColumnName()
                    : nameConversion == null ? column.fieldName() : nameConversion.convert(column.fieldName());
            map.putIfAbsent(key(column.tableName(), columnName),
                    new PlatformEncryptedColumn(columnName, column.encryptType(), column.plainLength()));
        }
        if (dead > 0) {
            log.warn("平台加密列白名单编译期描述含 {} 条无法加载实体类的条目（源码已删除或构建产物陈旧），已忽略", dead);
        }
        for (var entityClass : fallbackEntities) {
            if (entityClass == null || !covered.add(entityClass.getName())) {
                continue;
            }
            addEntityColumns(map, nameConversion, entityClass);
        }
        return Map.copyOf(map);
    }

    /**
     * 按运行期反射口径补充单个实体的加密列（仅编译期未覆盖的实体）
     *
     * @param map            白名单映射（原地补充）
     * @param nameConversion 命名转换实现，可为 null
     * @param entityClass    实体类
     */
    private static void addEntityColumns(Map<String, PlatformEncryptedColumn> map,
                                         @Nullable NameConversion nameConversion, Class<?> entityClass) {
        var tableName = DynamicTableFacade.tableNameOrNull(entityClass);
        if (StringUtils.isEmpty(tableName)) {
            return;
        }
        for (var column : DynamicTableFacade.platformEncryptedColumns(nameConversion, entityClass)) {
            map.putIfAbsent(key(tableName, column.column()), column);
        }
    }

    /**
     * 实体类当前是否可加载：描述引用的类在正常构建产物中恒存在，加载失败说明索引陈旧（源码删除或构建未刷新）
     *
     * @param entityName 实体 binary name
     * @return 可加载返回 true
     */
    private static boolean entityClassPresent(String entityName) {
        try {
            Class.forName(entityName, false, PlatformEncryptedColumnRegistry.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError | SecurityException e) {
            return false;
        }
    }

    /**
     * 查询键归一（表名.列名 均小写）
     *
     * @param table  物理表名
     * @param column 物理列名
     * @return 归一化查询键
     */
    static String key(String table, String column) {
        return table.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT);
    }
}
