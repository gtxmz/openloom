package com.openloom.common.index;

import lombok.extern.slf4j.XSlf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 编译期索引注册表：聚合各模块经 ServiceLoader 暴露的 {@link EntityIndexProvider}，
 * 为运行期消费方提供只读的实体名与加密列快照。
 * <p>发现策略：首次查询时懒加载 {@code META-INF/services} 下的全部 provider，单个 provider 加载或读取失败
 * 仅告警隔离，不阻断启动；协议版本不匹配、模块标识重复的 provider 被忽略。业务插件类加载器晚加载时
 * 可调用 {@link #register(EntityIndexProvider)} 后注册，{@link #reload()} 重建快照，
 * {@link #revision()} 供消费方感知变更并刷新派生缓存。</p>
 * <p>安全约束：本类只加载 provider 实现类（纯常量），绝不加载索引中描述的业务实体类；
 * 未发现任何 provider 时返回空集合，由调用方回退原有编译期常量或反射口径。</p>
 */
@XSlf4j
public final class EntityIndexRegistry {

    /**
     * 快照构建与重载锁
     */
    private static final Object LOCK = new Object();

    /**
     * 运行期显式注册的 provider（业务插件类加载器场景与测试注入）
     */
    private static final List<EntityIndexProvider> EXPLICIT_PROVIDERS = new CopyOnWriteArrayList<>();

    /**
     * 快照版本号：每次重建递增，消费方据此懒刷新派生缓存
     */
    private static final AtomicLong REVISION = new AtomicLong();

    /**
     * 当前不可变快照，null 表示尚未加载
     */
    private static volatile Snapshot snapshot;

    private EntityIndexRegistry() {
    }

    /**
     * 重新发现并构建索引快照，版本号递增
     */
    public static void reload() {
        synchronized (LOCK) {
            snapshot = build();
            REVISION.incrementAndGet();
        }
    }

    /**
     * 注册运行期发现的 provider 并立即重建快照；同一实现类重复注册幂等
     *
     * @param provider 索引提供者
     */
    public static void register(EntityIndexProvider provider) {
        if (provider == null) {
            return;
        }
        var exists = EXPLICIT_PROVIDERS.stream().anyMatch(i -> i.getClass() == provider.getClass());
        if (!exists) {
            EXPLICIT_PROVIDERS.add(provider);
        }
        reload();
    }

    /**
     * 当前快照版本号；首次加载前为 0
     *
     * @return 版本号
     */
    public static long revision() {
        return REVISION.get();
    }

    /**
     * 已生效的 provider 清单（构建时已过滤协议版本与重复模块）
     *
     * @return provider 只读清单
     */
    public static List<EntityIndexProvider> providers() {
        return ensure().providers();
    }

    /**
     * 已索引的实体类名并集
     *
     * @return 实体类名集合（只读）
     */
    public static Set<String> entityNames() {
        return ensure().entityNames();
    }

    /**
     * 全部加密列描述（不做名称解析，由消费方按 NameConversion 口径处理）
     *
     * @return 加密列描述只读清单
     */
    public static List<EncryptedColumnSpec> encryptedColumns() {
        return ensure().encryptedColumns();
    }

    /**
     * 是否所有 provider 都声明加密列描述完整
     *
     * @return 无 provider 或任一不完整时返回 false
     */
    public static boolean encryptedColumnsComplete() {
        return ensure().encryptedColumnsComplete();
    }

    /**
     * 获取快照，首次访问时懒加载
     *
     * @return 当前快照
     */
    private static Snapshot ensure() {
        var current = snapshot;
        if (current != null) {
            return current;
        }
        synchronized (LOCK) {
            if (snapshot == null) {
                snapshot = build();
            }
            return snapshot;
        }
    }

    /**
     * 发现全部 provider 并构建不可变快照
     *
     * @return 快照
     */
    private static Snapshot build() {
        var candidates = new ArrayList<Candidate>();
        var moduleIds = new HashSet<String>();
        for (var provider : discover()) {
            var moduleId = safe(provider, "moduleId", provider::moduleId);
            if (moduleId == null || moduleId.isEmpty()) {
                moduleId = provider.getClass().getName();
            }
            var version = safe(provider, "protocolVersion", provider::protocolVersion);
            if (version == null || version != EntityIndexProvider.PROTOCOL_VERSION) {
                log.warn("编译期索引模块[{}]协议版本[{}]与运行期[{}]不匹配，已忽略", moduleId, version,
                        EntityIndexProvider.PROTOCOL_VERSION);
                continue;
            }
            if (!moduleIds.add(moduleId)) {
                log.warn("编译期索引模块标识[{}]重复，保留首个 provider[{}]", moduleId, provider.getClass().getName());
                continue;
            }
            candidates.add(new Candidate(moduleId, provider));
        }
        candidates.sort(Comparator.comparing(Candidate::moduleId));
        var accepted = new ArrayList<EntityIndexProvider>();
        var entityNames = new TreeSet<String>();
        var encryptedColumns = new ArrayList<EncryptedColumnSpec>();
        var complete = !candidates.isEmpty();
        for (var candidate : candidates) {
            var provider = candidate.provider();
            accepted.add(provider);
            complete &= Boolean.TRUE.equals(safe(provider, "encryptedColumnsComplete",
                    provider::encryptedColumnsComplete));
            entityNames.addAll(safeList(provider, "entityNames", provider::entityNames));
            safeList(provider, "encryptedColumns", provider::encryptedColumns).stream()
                    .filter(Objects::nonNull)
                    .forEach(encryptedColumns::add);
        }
        log.info("编译期索引加载完成：provider={}（{}），实体={}，加密列={}，加密列描述完整={}",
                accepted.size(), candidates.stream().map(Candidate::moduleId).toList(),
                entityNames.size(), encryptedColumns.size(), complete);
        return new Snapshot(List.copyOf(accepted), Set.copyOf(entityNames), List.copyOf(encryptedColumns), complete);
    }

    /**
     * 发现 ServiceLoader 与显式注册的 provider（按实现类去重，保持发现顺序）
     *
     * @return provider 清单
     */
    private static List<EntityIndexProvider> discover() {
        var providers = new ArrayList<EntityIndexProvider>();
        var types = new HashSet<Class<?>>();
        var classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = EntityIndexRegistry.class.getClassLoader();
        }
        var iterator = ServiceLoader.load(EntityIndexProvider.class, classLoader).iterator();
        while (true) {
            try {
                if (!iterator.hasNext()) {
                    break;
                }
                var provider = iterator.next();
                if (types.add(provider.getClass())) {
                    providers.add(provider);
                }
            } catch (ServiceConfigurationError | RuntimeException | LinkageError e) {
                log.warn("加载编译期索引 provider 失败，跳过该条目: {}", e.toString());
            }
        }
        for (var provider : EXPLICIT_PROVIDERS) {
            if (types.add(provider.getClass())) {
                providers.add(provider);
            }
        }
        return providers;
    }

    /**
     * 安全读取单个 provider 的标量值
     *
     * @param provider provider
     * @param section  名称（日志用）
     * @param supplier 读取动作
     * @param <T>      返回类型
     * @return 读取结果；失败返回 null
     */
    private static <T> T safe(EntityIndexProvider provider, String section, Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (RuntimeException | LinkageError e) {
            log.warn("读取编译期索引[module={}, section={}]失败，按未索引处理: {}",
                    provider.getClass().getName(), section, e.toString());
            return null;
        }
    }

    /**
     * 安全读取单个 provider 的索引清单（失败或返回 null 时退化为空清单）
     *
     * @param provider provider
     * @param section  名称（日志用）
     * @param supplier 读取动作
     * @param <T>      元素类型
     * @return 索引清单，非 null
     */
    private static <T> List<T> safeList(EntityIndexProvider provider, String section, Supplier<List<T>> supplier) {
        try {
            var list = supplier.get();
            return list == null ? List.of() : list;
        } catch (RuntimeException | LinkageError e) {
            log.warn("读取编译期索引[module={}, section={}]失败，按未索引处理: {}",
                    provider.getClass().getName(), section, e.toString());
            return List.of();
        }
    }

    /**
     * 待生效的 provider 及其模块标识
     *
     * @param moduleId 模块标识
     * @param provider provider
     */
    private record Candidate(String moduleId, EntityIndexProvider provider) {
    }

    /**
     * 不可变索引快照
     *
     * @param providers                生效的 provider 清单
     * @param entityNames              实体类名并集
     * @param encryptedColumns         加密列描述并集
     * @param encryptedColumnsComplete 所有 provider 是否均声明加密列完整
     */
    private record Snapshot(List<EntityIndexProvider> providers, Set<String> entityNames,
                            List<EncryptedColumnSpec> encryptedColumns, boolean encryptedColumnsComplete) {
    }
}
