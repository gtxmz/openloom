package com.openloom.core.service.impl.dydatasource;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dydatasource.SysJdbcDriverFileEntity;
import com.openloom.core.domain.event.Message;
import com.openloom.core.event.JdbcDriverEvent;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.sql.Driver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自定义驱动运行时：按 driverId 从统一存储懒加载 JAR，登记隔离类加载器与驱动实例。
 * <p>同一驱动条目共享一个 {@link Driver} 实例（{@code Driver#connect} 线程安全）；
 * 取连接不经过 {@code DriverManager}，避免驱动静态块自注册造成的多版本串味。</p>
 * <p>集群模式下订阅驱动删除事件通知各节点调用 {@link #invalidate(Long)} 关闭类加载器；
 * 类加载器只是内存缓存，事件丢失不影响文件与元数据正确性。</p>
 */
@Component
@Slf4j
public class JdbcDriverRuntimeRegistry {
    @Inject
    private EasyEntityQuery db;
    @Inject
    private JdbcDriverFileStore fileStore;
    @Inject
    private IEventBusService eventBusService;

    private final Map<Long, DriverRuntime> runtimes = new ConcurrentHashMap<>();

    /**
     * 集群模式下订阅驱动删除事件，通知本节点关闭对应类加载器
     */
    @Init
    public void init() {
        if (!ClusterUtils.isClusterMode()) {
            return;
        }
        eventBusService.subscribe(JdbcDriverEvent.class, this::onJdbcDriverEvent);
    }

    void onJdbcDriverEvent(Message<JdbcDriverEvent> message) {
        if (message == null || message.data() == null) {
            return;
        }
        if (message.nodeId() == IdUtils.getWorkerId()) {
            return;
        }
        var event = message.data();
        if (event.type() != BusinessType.DELETE || event.id() == null) {
            return;
        }
        try {
            invalidate(event.id());
        } catch (Throwable e) {
            log.warn("驱动[{}]删除事件本地失效异常（忽略）", event.id(), e);
        }
    }

    /**
     * 取驱动实例（首次调用按 driverId 加载全部 JAR）
     *
     * @param driverId        驱动ID
     * @param driverClassName 驱动类名
     * @return 驱动实例
     */
    public Driver driverOf(Long driverId, String driverClassName) {
        return runtime(driverId).driver(driverClassName);
    }

    /**
     * 取驱动记录对应的类加载器
     *
     * @param driverId 驱动ID
     * @return 类加载器
     */
    public ClassLoader classLoaderOf(Long driverId) {
        return runtime(driverId).classLoader();
    }

    /**
     * 该驱动是否已在本节点加载
     *
     * @param driverId 驱动ID
     * @return 已加载返回 true
     */
    public boolean isLoaded(Long driverId) {
        return runtimes.containsKey(driverId);
    }

    /**
     * 取或加载驱动运行时
     *
     * @param driverId 驱动ID
     * @return 运行时
     */
    public DriverRuntime runtime(Long driverId) {
        if (driverId == null) {
            throw new BusinessException("驱动ID不能为空");
        }
        return runtimes.computeIfAbsent(driverId, this::loadRuntime);
    }

    /**
     * 失效并关闭指定驱动的类加载器
     *
     * @param driverId 驱动ID
     */
    public void invalidate(Long driverId) {
        DriverRuntime runtime = runtimes.remove(driverId);
        if (runtime != null) {
            runtime.close();
        }
    }

    /**
     * 清理数据库中已不存在的驱动运行时（事件丢失兜底）
     *
     * @param existingIds 数据库中仍存在的驱动ID集合；null 表示未知，不做清理
     * @return 关闭的运行时数量
     */
    public int pruneAbsent(Set<Long> existingIds) {
        if (existingIds == null) {
            return 0;
        }
        int closed = 0;
        for (Long driverId : new ArrayList<>(runtimes.keySet())) {
            if (existingIds.contains(driverId)) {
                continue;
            }
            try {
                invalidate(driverId);
                closed++;
            } catch (Throwable e) {
                log.warn("清理已删除驱动[{}]本地运行时异常（忽略）", driverId, e);
            }
        }
        if (closed > 0) {
            log.info("驱动运行态兜底清理：关闭{}个已删除驱动的类加载器", closed);
        }
        return closed;
    }

    private DriverRuntime loadRuntime(Long driverId) {
        List<SysJdbcDriverFileEntity> files = db.queryable(SysJdbcDriverFileEntity.class)
                .where(f -> f.driverId().eq(driverId))
                .orderBy(f -> f.sort().asc())
                .toList();
        if (files.isEmpty()) {
            throw new BusinessException("自定义驱动[" + driverId + "]没有可用文件，请重新上传");
        }
        List<byte[]> jars = new ArrayList<>(files.size());
        for (SysJdbcDriverFileEntity file : files) {
            jars.add(fileStore.load(file));
        }
        var classLoader = new JarMemoryClassLoader("jdbc-driver-" + driverId, jars, getClass().getClassLoader());
        log.info("自定义驱动[{}]已加载，文件数：{}", driverId, jars.size());
        return new DriverRuntime(driverId, classLoader);
    }

    /**
     * 单个驱动的运行时：类加载器 + 已实例化的驱动类
     */
    public static final class DriverRuntime implements AutoCloseable {
        private final Long driverId;
        private final JarMemoryClassLoader classLoader;
        private final Map<String, Driver> drivers = new ConcurrentHashMap<>();

        private DriverRuntime(Long driverId, JarMemoryClassLoader classLoader) {
            this.driverId = driverId;
            this.classLoader = classLoader;
        }

        /**
         * 取（或首次实例化）驱动
         *
         * @param driverClassName 驱动类名
         * @return 驱动实例
         */
        public Driver driver(String driverClassName) {
            if (StringUtils.isEmpty(driverClassName)) {
                throw new BusinessException("自定义驱动[" + driverId + "]未指定驱动类名");
            }
            return drivers.computeIfAbsent(driverClassName, this::instantiate);
        }

        /**
         * 驱动类加载器
         *
         * @return 类加载器
         */
        public JarMemoryClassLoader classLoader() {
            return classLoader;
        }

        private Driver instantiate(String className) {
            try {
                Class<?> clazz = Class.forName(className, true, classLoader);
                if (!Driver.class.isAssignableFrom(clazz)) {
                    throw new BusinessException("驱动类[" + className + "]未实现 java.sql.Driver");
                }
                return (Driver) clazz.getDeclaredConstructor().newInstance();
            } catch (BusinessException e) {
                throw e;
            } catch (Throwable e) {
                throw new BusinessException("加载驱动类[" + className + "]失败，请检查依赖 JAR 是否齐全: "
                        + rootMessage(e), e);
            }
        }

        @Override
        public void close() {
            drivers.clear();
            classLoader.close();
        }

        private static String rootMessage(Throwable e) {
            Throwable current = e;
            while (current.getCause() != null && current.getCause() != current) {
                current = current.getCause();
            }
            String message = current.getMessage();
            return StringUtils.isNotEmpty(message) ? message : current.getClass().getSimpleName();
        }
    }
}
