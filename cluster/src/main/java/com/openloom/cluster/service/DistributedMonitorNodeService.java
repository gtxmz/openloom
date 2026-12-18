package com.openloom.cluster.service;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.monitor.MonitorForwardDTO;
import com.openloom.core.domain.monitor.MonitorSeriesPointDTO;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.monitor.IMonitorNodeService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.IpUtils;
import com.openloom.core.service.impl.monitor.MonitorSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RList;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 集群形态的监控节点服务：各节点快照写入共享缓存并带TTL，
 * 在线节点清单即缓存key集合，节点宕机后最迟TTL到期自动消失，无需注册表与心跳。
 */
@XSlf4j
@Component
public class DistributedMonitorNodeService implements IMonitorNodeService {
    /**
     * 快照缓存TTL（秒）：约18个采集周期，容忍短时抖动
     */
    private static final int SNAPSHOT_TTL_SECONDS = 90;
    /**
     * 节点清单微缓存时长（毫秒）：pattern扫描是O(keyspace)操作，避免多个用户每5秒各扫一次
     */
    private static final long LIST_CACHE_MILLIS = 3000L;

    @Inject
    protected ICacheService cacheService;
    @Inject
    protected RedissonClient client;
    @Inject
    protected INodeRegistryService nodeRegistryService;

    /**
     * 本节点静态信息（IP枚举成本较高，缓存一份）
     */
    private volatile SysMonitorSnapshotDTO nodeInfo;
    private volatile List<SysMonitorSnapshotDTO> cachedList;
    private volatile long cachedListAt;
    /**
     * 清单加载单飞标记：扫描共享缓存是跨网络操作，只允许一个线程执行，其余线程不阻塞
     */
    private final AtomicBoolean listLoading = new AtomicBoolean(false);

    @Override
    public SysMonitorSnapshotDTO currentNode() {
        SysMonitorSnapshotDTO info = nodeInfo;
        if (info == null) {
            synchronized (this) {
                info = nodeInfo;
                if (info == null) {
                    info = buildNodeInfo();
                    nodeInfo = info;
                }
            }
        }
        SysMonitorSnapshotDTO dto = new SysMonitorSnapshotDTO();
        dto.setNodeId(info.getNodeId());
        dto.setNodeKey(info.getNodeKey());
        dto.setNodeIp(info.getNodeIp());
        dto.setHostName(info.getHostName());
        return dto;
    }

    @Override
    public void saveLatest(SysMonitorSnapshotDTO snapshot) {
        if (snapshot == null || snapshot.getNodeId() == null) {
            return;
        }
        cacheService.store(CacheKey.MONITOR_SNAPSHOT + snapshot.getNodeId(), snapshot, SNAPSHOT_TTL_SECONDS);
    }

    @Override
    public SysMonitorSnapshotDTO getLatest(int nodeId) {
        try {
            return cacheService.get(CacheKey.MONITOR_SNAPSHOT + nodeId, SysMonitorSnapshotDTO.class);
        } catch (Throwable e) {
            log.error("==> 读取节点{}的系统监控快照失败", nodeId, e);
            return null;
        }
    }

    @Override
    public List<SysMonitorSnapshotDTO> listLatestSnapshots() {
        long now = System.currentTimeMillis();
        List<SysMonitorSnapshotDTO> list = cachedList;
        if (list != null && now - cachedListAt < LIST_CACHE_MILLIS) {
            return list;
        }
        //单飞：加载过程不持锁，抢不到加载权的线程直接返回旧清单，避免扫描期间阻塞其他监控请求
        if (!listLoading.compareAndSet(false, true)) {
            return list == null ? fallbackSelf() : list;
        }
        try {
            list = loadSnapshots();
            cachedList = list;
            cachedListAt = System.currentTimeMillis();
            return list;
        } finally {
            listLoading.set(false);
        }
    }

    private List<SysMonitorSnapshotDTO> loadSnapshots() {
        try {
            List<SysMonitorSnapshotDTO> list = cacheService
                    .getList(CacheKey.MONITOR_SNAPSHOT + "*", SysMonitorSnapshotDTO.class)
                    .stream()
                    .map(item -> item.value)
                    .filter(Objects::nonNull)
                    .filter(item -> item.getNodeId() != null)
                    .sorted(Comparator.comparing(SysMonitorSnapshotDTO::getNodeId))
                    .toList();
            if (!list.isEmpty()) {
                return list;
            }
        } catch (Throwable e) {
            log.error("==> 读取集群监控节点列表失败，降级为仅本节点", e);
        }
        return fallbackSelf();
    }

    /**
     * 全量清单不可用时的兜底：仅返回本节点快照
     *
     * @return 单节点清单
     */
    private List<SysMonitorSnapshotDTO> fallbackSelf() {
        SysMonitorSnapshotDTO self = getLatest(IdUtils.getWorkerId());
        if (self == null) {
            return List.of();
        }
        //兜底快照可能由旧版本写入未带集群节点标识，返回前按本节点注册ID补齐
        if (self.getNodeKey() == null && nodeRegistryService != null) {
            self.setNodeKey(nodeRegistryService.getNodeId());
        }
        return List.of(self);
    }

    @Override
    public void appendTrend(int nodeId, MonitorSeriesPointDTO point) {
        if (point == null || point.getTimeMillis() == null) {
            return;
        }
        try {
            RList<String> list = trendList(nodeId);
            int size = list.size();
            if (size > 0) {
                MonitorSeriesPointDTO tail = JsonUtils.deserialize(list.get(size - 1), MonitorSeriesPointDTO.class);
                if (tail != null && Objects.equals(tail.getTimeMillis(), point.getTimeMillis())) {
                    return;
                }
            }
            list.add(JsonUtils.serialize(point));
            size++;
            if (size > TREND_MAX_POINTS) {
                list.trim(size - TREND_MAX_POINTS, -1);
            }
            //无新写入（节点下线）时缓冲整体过期消失，避免残留旧曲线
            list.expire(Duration.ofMinutes(TREND_KEEP_MINUTES + 1L));
        } catch (Throwable e) {
            log.error("==> 写入节点{}的监控趋势失败", nodeId, e);
        }
    }

    @Override
    public List<MonitorSeriesPointDTO> listTrend(int nodeId, long sinceMillis) {
        try {
            List<String> values = trendList(nodeId).readAll();
            List<MonitorSeriesPointDTO> result = new ArrayList<>(values.size());
            for (String value : values) {
                MonitorSeriesPointDTO point = JsonUtils.deserialize(value, MonitorSeriesPointDTO.class);
                if (point != null && point.getTimeMillis() != null && point.getTimeMillis() >= sinceMillis) {
                    result.add(point);
                }
            }
            return result;
        } catch (Throwable e) {
            log.error("==> 读取节点{}的监控趋势失败", nodeId, e);
            return List.of();
        }
    }

    private RList<String> trendList(int nodeId) {
        return client.getList(cacheService.getFinalKey(CacheKey.MONITOR_TREND + nodeId), StringCodec.INSTANCE);
    }

    @Override
    public void saveForward(int nodeId, MonitorForwardDTO forward) {
        if (forward == null) {
            return;
        }
        try {
            cacheService.store(CacheKey.MONITOR_FORWARD + nodeId, forward, SNAPSHOT_TTL_SECONDS);
        } catch (Throwable e) {
            log.error("==> 上报节点{}的转发指标失败", nodeId, e);
        }
    }

    @Override
    public Map<Integer, MonitorForwardDTO> listLatestForwards() {
        var result = new TreeMap<Integer, MonitorForwardDTO>();
        try {
            for (var item : cacheService.getList(CacheKey.MONITOR_FORWARD + "*", MonitorForwardDTO.class)) {
                if (item == null || item.value == null || item.key == null) {
                    continue;
                }
                var suffix = item.key.substring(item.key.lastIndexOf(':') + 1);
                try {
                    result.put(Integer.parseInt(suffix), item.value);
                } catch (NumberFormatException e) {
                    log.debug("忽略无法解析节点ID的转发指标键：{}", item.key);
                }
            }
        } catch (Throwable e) {
            log.error("==> 读取集群节点转发指标失败", e);
        }
        return result;
    }

    private SysMonitorSnapshotDTO buildNodeInfo() {
        SysMonitorSnapshotDTO info = new SysMonitorSnapshotDTO();
        info.setNodeId(IdUtils.getWorkerId());
        info.setNodeKey(nodeRegistryService.getNodeId());
        info.setNodeIp(String.join(",", IpUtils.getLocal()));
        info.setHostName(MonitorSupport.hostName());
        return info;
    }
}
