package com.openloom.core.service.impl.api;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.common.constant.CacheKey;
import com.openloom.core.domain.api.SysApiClientDTO;
import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.api.proxy.SysApiClientEntityProxy;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.event.ApiClientEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.api.IApiClientService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.common.domain.common.BusinessType;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.ConnectionPool;
import okhttp3.Credentials;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import javax.net.ssl.*;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 将OkHttpClient维护成单例模式
 */
@XSlf4j
@Component
@Valid
public class ApiClientService extends BaseService<SysApiClientEntity, SysApiClientEntityProxy> implements IApiClientService, ISeedImportService {
    /**
     * 本地 client 与共享缓存实体核对更新时间的最小间隔（毫秒），兜底失效事件丢失
     */
    private static final long CLIENT_VERIFY_INTERVAL_MS = 30_000L;

    /**
     * 本地缓存的 OkHttpClient 及其来源配置更新时间
     *
     * @param client      OkHttpClient 实例
     * @param updateTime  构建时对应实体配置的更新时间
     * @param verifiedAt  最近一次与共享缓存实体核对的时间（epoch 毫秒）
     */
    protected record CachedClient(OkHttpClient client, LocalDateTime updateTime, long verifiedAt) {
    }

    protected final Map<Long, CachedClient> clientMap = new ConcurrentHashMap<>();
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysApiClientEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService,
                CacheKey.API_CLIENT_ALL + "," + CacheKey.API_CLIENT_DTO_ALL, CacheKey.API_CLIENT_TAG));
        return inserted;
    }

    @Init
    public void init() {
        eventBusService.subscribe("log", ILoggingEvent.class, message -> {
            var e = message.data();
            System.out.println(StringUtils.format("\033[34m{}  {} #{} [-{}]\033[0m",e.getLevel(),
                    e.getInstant().atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")),
                    ProcessHandle.current().pid(),
                    e.getThreadName()));
            System.out.println(message.data().getFormattedMessage());
        });
        eventBusService.subscribe(ApiClientEvent.class, message -> {
            if (message.nodeId() == IdUtils.getWorkerId()) {
                return;
            }
            var data = message.data();
            if (data == null) {
                return;
            }
            if (data.ids() != null) {
                data.ids().forEach(clientMap::remove);
            }
            if (data.id() != null) {
                clientMap.remove(data.id());
            }
        });
        ThreadUtils.run(() -> {
            try {
                query().configure(c -> c.setPrintSQL(false))
                        .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysApiClientEntity.class))))
                        .toList()
                        .forEach(this::getHttpClientByEntity);
            } catch (Exception e) {
                log.error("初始化ApiClient失败", e);
            }
        });
    }

    @Override
    public OkHttpClient getHttpClientById(Long id) {
        if (id == null) {
            return null;
        }
        var cached = clientMap.get(id);
        var now = System.currentTimeMillis();
        if (cached != null && now - cached.verifiedAt() < CLIENT_VERIFY_INTERVAL_MS) {
            return cached.client();
        }
        var entity = getById(id);
        if (entity == null) {
            return null;
        }
        return getHttpClientByEntity(entity);
    }

    @Override
    @Cache(key = CacheKey.API_CLIENT + ":${name}", seconds = 3600, tags = CacheKey.API_CLIENT_TAG)
    public SysApiClientEntity getByName(String name) {
        if (StringUtils.isEmpty(name)) {
            return null;
        }
        return query(apiClient -> apiClient.name().eq(name)).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.API_CLIENT + ":${id}", seconds = 3600, tags = CacheKey.API_CLIENT_TAG)
    public SysApiClientEntity getById(Long id) {
        if (id == null) {
            return null;
        }
        var entity = queryById(id);
        if (entity == null) {
            throw new ArgumentException("ApiClientId[" + id + "]不存在");
        }
        getHttpClientByEntity(entity);
        return entity;
    }

    @Override
    @Cache(key = CacheKey.API_CLIENT_ALL, seconds = 3600, tags = CacheKey.API_CLIENT_TAG)
    public List<SysApiClientEntity> getList() {
        return queryList();
    }

    @Override
    @CacheRemove(tags = CacheKey.API_CLIENT_TAG)
    public void update(@NotNull(message = "参数不能为null") @Validated SysApiClientDTO dto) {
        if (dto.getId() == null) {
            throw new ArgumentException("id不能为空");
        }
        checkDTO(dto);
        getById(dto.getId());
        var entity = dto.toEntity();
        update(entity);
        eventBusService.publishAsync(new ApiClientEvent(BusinessType.UPDATE, entity.getId()));
    }

    @Override
    @CacheRemove(keys = CacheKey.API_CLIENT_ALL + "," + CacheKey.API_CLIENT_DTO_ALL)
    public void add(@NotNull(message = "参数不能为null") @Validated SysApiClientDTO dto) {
        checkDTO(dto);
        insert(dto.toEntity());
    }

    @Override
    @CacheRemove(tags = CacheKey.API_CLIENT_TAG)
    public void delete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        deleteByIds(ids);
        ids.forEach(clientMap::remove);
        eventBusService.publishAsync(new ApiClientEvent(BusinessType.DELETE, ids));
    }

    @Override
    @Cache(key = CacheKey.API_CLIENT_DTO_ALL, seconds = 3600, tags = CacheKey.API_CLIENT_TAG)
    public List<SysApiClientDTO> getVoList() {
        return queryList(SysApiClientDTO.class);
    }

    @Override
    public OkHttpClient getHttpClientByEntity(@NotNull(message = "参数不能为null") SysApiClientEntity entity) {
        AssertUtils.notNull(entity.getId(), "id不能为空");
        var id = entity.getId();
        var updateTime = entity.getUpdateTime();
        var now = System.currentTimeMillis();
        var holder = new AtomicReference<OkHttpClient>();
        clientMap.compute(id, (_, old) -> {
            if (old != null && Objects.equals(old.updateTime(), updateTime)) {
                holder.set(old.client());
                if (now - old.verifiedAt() < CLIENT_VERIFY_INTERVAL_MS) {
                    return old;
                }
                return new CachedClient(old.client(), old.updateTime(), now);
            }
            var built = buildHttpClient(entity);
            holder.set(built);
            return new CachedClient(built, updateTime, now);
        });
        return holder.get();
    }

    @Override
    public OkHttpClient buildHttpClient(@NotNull(message = "参数不能为null") SysApiClientEntity entity) {
        AssertUtils.notNull(entity, "客户端配置不能为空");
        var builder = getBuilder(entity);
        // 使用自定义线程池（默认为虚拟线程池）
        builder.dispatcher(new Dispatcher(ThreadUtils.getThreadPool()));
        builder.connectionPool(new ConnectionPool(10, 5, TimeUnit.MINUTES));
        // 设置了忽略SSL证书错误
        if (entity.getIgnoreSsl() != null && entity.getIgnoreSsl()) {
            builder.sslSocketFactory(getSSLSocketFactory(), getX509TrustManager());
        }
        // 连接超时
        if (entity.getConnectTimeout() != null) {
            builder.connectTimeout(entity.getConnectTimeout(), TimeUnit.SECONDS);
        }
        // 写入超时
        if (entity.getWriteTimeout() != null) {
            builder.writeTimeout(entity.getWriteTimeout(), TimeUnit.SECONDS);
        }
        // 读取超时
        if (entity.getReadTimeout() != null) {
            builder.readTimeout(entity.getReadTimeout(), TimeUnit.SECONDS);
        }
        // 整个请求超时，默认120秒
        builder.callTimeout(entity.getCallTimeout() == null ? 120 : entity.getCallTimeout(), TimeUnit.SECONDS);
        // 不自动重连
        builder.retryOnConnectionFailure(false);
        return builder.build();
    }

    protected void checkDTO(SysApiClientDTO dto) {
        AssertUtils.notNull(dto, "参数不能为空");
        if (StringUtils.isNotEmpty(dto.getProxyServer()) && dto.getProxyPort() == null) {
            throw new ArgumentException("代理服务器端口不能为空");
        }
        if (dto.getProxyPort() != null && dto.getProxyPort() <= 0) {
            throw new ArgumentException("代理服务器端口不能小于等于0");
        }
        if (StringUtils.isNotEmpty(dto.getProxyUsername()) && StringUtils.isEmpty(dto.getProxyPassword())) {
            throw new ArgumentException("代理服务器账号必须设置密码");
        }
        if (dto.getConnectTimeout() != null && dto.getConnectTimeout() < 0) {
            throw new ArgumentException("连接超时时间不能小于0");
        }
        if (dto.getWriteTimeout() != null && dto.getWriteTimeout() < 0) {
            throw new ArgumentException("写入超时时间不能小于0");
        }
        if (dto.getReadTimeout() != null && dto.getReadTimeout() < 0) {
            throw new ArgumentException("读取超时时间不能小于0");
        }
        if (dto.getCallTimeout() != null && dto.getCallTimeout() < 0) {
            throw new ArgumentException("调用超时时间不能小于0");
        }
    }

    protected OkHttpClient.Builder getBuilder(SysApiClientEntity entity) {
        var builder = new OkHttpClient.Builder();
        // 如果设置了代理
        if (StringUtils.isNotEmpty(entity.getProxyServer()) && entity.getProxyPort() != null) {
            var proxy = new Proxy(Proxy.Type.HTTP,
                    new InetSocketAddress(entity.getProxyServer(), entity.getProxyPort()));
            builder.proxy(proxy);
            // 如果设置了账号
            if (StringUtils.isNotEmpty(entity.getProxyUsername())) {
                builder.proxyAuthenticator((_, response) -> {
                    String credential = Credentials.basic(entity.getProxyUsername(), entity.getProxyPassword());
                    return response.request().newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build();
                });
            }
        }
        return builder;
    }

    protected SSLSocketFactory getSSLSocketFactory() {
        try {
            SSLContext sslContext = SSLContext.getInstance("SSL");
            sslContext.init(null, getTrustManager(), new SecureRandom());
            return sslContext.getSocketFactory();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    protected X509TrustManager getX509TrustManager() {
        X509TrustManager trustManager = null;
        try {
            TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagerFactory.init((KeyStore) null);
            TrustManager[] trustManagers = trustManagerFactory.getTrustManagers();
            if (trustManagers.length != 1 || !(trustManagers[0] instanceof X509TrustManager)) {
                throw new IllegalStateException("Unexpected default trust managers:" + Arrays.toString(trustManagers));
            }
            trustManager = (X509TrustManager) trustManagers[0];
        } catch (Exception ignore) {
        }
        //获取失败时回退到全信任的TrustManager，避免传null导致OkHttp抛IllegalArgumentException，保证ignoreSsl=true场景可用
        if (trustManager == null) {
            trustManager = (X509TrustManager) getTrustManager()[0];
        }
        return trustManager;
    }

    protected TrustManager[] getTrustManager() {
        return new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[]{};
                    }
                }
        };
    }
}
