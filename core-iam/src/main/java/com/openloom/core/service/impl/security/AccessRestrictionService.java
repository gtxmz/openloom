package com.openloom.core.service.impl.security;

import com.easy.query.core.basic.jdbc.tx.Transaction;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.security.PolicyType;
import com.openloom.core.domain.security.SysArDTO;
import com.openloom.core.domain.security.SysArEntity;
import com.openloom.core.domain.security.proxy.SysArEntityProxy;
import com.openloom.core.event.AREvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.security.IAccessRestrictionService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.time.*;
import java.util.ArrayList;
import java.util.List;

/**
 * 访问限制策略服务（仅策略的增删改查，具体限制访问的代码在GlobalFilter中）
 */
@Component
@Valid
@XSlf4j
public class AccessRestrictionService extends BaseService<SysArEntity, SysArEntityProxy> implements IAccessRestrictionService, TableSyncProvider {
    @Inject
    protected IEventBusService eventBusService;
    /**
     * 策略不可变快照：整表替换，读路径无锁线程安全
     */
    protected volatile List<AR> arList = List.of();
    private volatile boolean refreshRunning;
    private Thread refreshWorker;
    protected final String businessName = "访问控制策略";

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysArEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    protected static class AR {
        Long id;
        Long startIp;
        Long endIp;
        Long startTime;
        Long endTime;
        boolean isAccept;
    }

    @Init
    public void init() {
        loadArList();
        eventBusService.subscribe(AREvent.class, message -> {
            if (message.nodeId() != IdUtils.getWorkerId()) {
                loadArList();
            }
        });
        // 单机模式本地事件同步执行、增删改已直接重载，无需定时兜底；集群模式补周期刷新，兜底广播丢失与节点重启错窗
        if (ClusterUtils.isClusterMode()) {
            refreshRunning = true;
            refreshWorker = Thread.ofVirtual().name("openloom-ar-refresh").start(this::refreshLoop);
        }
    }

    @Destroy
    public void destroy() {
        refreshRunning = false;
        var current = refreshWorker;
        if (current != null) {
            current.interrupt();
        }
    }

    private void refreshLoop() {
        while (refreshRunning) {
            long seconds = Solon.cfg().getLong(ConfigKey.CLUSTER_AR_REFRESH_SECONDS, 30L);
            try {
                Thread.sleep(Math.max(5L, seconds) * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!refreshRunning) {
                return;
            }
            try {
                loadArList();
            } catch (Throwable e) {
                log.error("访问控制策略周期刷新失败", e);
            }
        }
    }

    @Override
    public List<SysArDTO> getList() {
        return query().configure(c -> c.setPrintSQL(false))
                .orderBy(ar -> ar.sort().asc())
                .select(SysArDTO.class).toList();
    }

    @Override
    public List<SysArDTO> getCacheList() {
        var beijingTimeZone = ZoneId.of("+8");
        return arList.stream().map(ar -> {
            var dto = new SysArDTO();
            dto.setId(ar.id);
            dto.setStartIp(IpUtils.longToIpv4(ar.startIp));
            dto.setEndIp(IpUtils.longToIpv4(ar.endIp));
            dto.setStartTime(ar.startTime == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(ar.startTime), beijingTimeZone));
            dto.setEndTime(ar.endTime == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(ar.endTime), beijingTimeZone));
            dto.setType(ar.isAccept ? PolicyType.ACCEPT : PolicyType.DENY);
            return dto;
        }).toList();
    }

    @Override
    @Lock(value = LockKey.AR_EDIT, name = businessName)
    public void add(@Validated @NotNull(message = "参数不能为null") SysArDTO dto) {
        dto.setBuildIn(false);//前端不允许创建系统内置的策略
        checkDTO(dto);
        var entity = dto.toEntity();
        entity.setId(IdUtils.getId());
        try (Transaction transaction = DbUtils.beginTransaction()) {
            insert(entity);
            if (!checkIp(ContextUtils.getIp(), getAvailableList())) {
                transaction.rollback();
                throw new ArgumentException("添加后你将无法访问系统，请确认规则");
            }
            transaction.commit();
        }
        loadArList();
        eventBusService.publishAsync(new AREvent(BusinessType.ADD, dto));
    }

    @Override
    @Lock(value = LockKey.AR_EDIT, name = businessName)
    public void update(@Validated @NotNull(message = "参数不能为null") SysArDTO dto) {
        AssertUtils.notNull(dto.getId(), "id不能为空");
        var entity = queryById(dto.getId());
        AssertUtils.notNull(entity, "id[" + dto.getId() + "]不存在");
        if (entity.getBuildIn()) {
            entity.setEnable(dto.getEnable());//内置策略只允许修改是否启用字段
        } else {
            checkDTO(dto);
            entity = dto.toEntity();
        }
        try (Transaction transaction = DbUtils.beginTransaction()) {
            update(entity);
            if (!checkIp(ContextUtils.getIp(), getAvailableList())) {
                transaction.rollback();
                throw new ArgumentException("修改后你将无法访问系统，请确认规则");
            }
            transaction.commit();
        }
        loadArList();
        eventBusService.publishAsync(new AREvent(BusinessType.UPDATE, dto));
    }

    @Override
    @Lock(value = LockKey.AR_EDIT, name = businessName)
    public void delete(@NotNull(message = "id不能为空") List<Long> ids) {
        var list = queryByIds(ids, SysArDTO.class);
        if (list.stream().anyMatch(entity -> entity.getBuildIn())) {
            throw new NotAllowedException("系统内置的策略不能删除");
        }
        try (Transaction transaction = DbUtils.beginTransaction()) {
            deleteByIds(ids);
            if (!checkIp(ContextUtils.getIp(), getAvailableList())) {
                transaction.rollback();
                throw new ArgumentException("删除后你将无法访问系统，请确认规则");
            }
            transaction.commit();
            eventBusService.publishAsync(new AREvent(BusinessType.DELETE, list));
        }
        loadArList();
    }

    @Override
    public void refresh() {
        loadArList();
        // 本节点立即重载，其它节点靠事件总线通知
        eventBusService.publishAsync(new AREvent(BusinessType.OTHER, null, null));
    }

    @Override
    public boolean isAccessAllowed(Context ctx) {
        if (ctx == null) {
            ctx = ContextUtils.getContextNotNull();
        }
        try {
            var ipStr = IpUtils.getIp(ctx);
            // 系统默认允许本地访问，不受访问控制策略的限制（回环地址精确匹配，避免伪造串命中）
            if (IpUtils.isLoopback(ipStr)) {
                return true;
            }
            return checkIp(IpUtils.ipv4ToLong(ipStr), arList);
        } catch (Throwable e) {
            log.error("访问控制验证时出错", e);
            return false;
        }
    }

    /**
     * 检查IP在指定的策略实体列表下是否被允许访问
     *
     * @param ipStr      ip字符串
     * @param entityList 访问控制策略实体列表
     * @return 是否被允许访问
     */
    protected boolean checkIp(String ipStr, List<SysArEntity> entityList) {
        if (ipStr == null) {
            return false;
        }
        // 系统默认允许本地访问，不受访问控制策略的限制（回环地址精确匹配，避免伪造串命中）
        if (IpUtils.isLoopback(ipStr)) {
            return true;
        }
        long now = System.currentTimeMillis();
        List<AR> list = new ArrayList<>();
        entityList.forEach(entity -> {
            var ar = entityToAr(entity);
            if (!(ar.endTime != null && ar.endTime < now)) {
                list.add(ar);
            }
        });
        return checkIp(IpUtils.ipv4ToLong(ipStr), list);
    }

    protected boolean checkIp(long ip, List<AR> list) {
        long now = System.currentTimeMillis();
        for (var ar : list) {
            // 还没到生效时间，跳过
            if (ar.startTime != null && ar.startTime > now) {
                log.debug("还没到生效时间，跳过");
                continue;
            }
            // 已过期，跳过
            if (ar.endTime != null && ar.endTime < now) {
                log.debug("已过期，跳过");
                continue;
            }
            // ip小于起始IP，跳过
            if (ar.startIp != null && ar.startIp > ip) {
                log.debug("ip小于起始IP，跳过");
                continue;
            }
            // ip大于终止IP，跳过
            if (ar.endIp != null && ar.endIp < ip) {
                log.debug("ip大于终止IP，跳过");
                continue;
            }
            // 前面没有跳过则说明匹配上，返回访问控制策略中配置的是否允许访问
            log.debug("匹配上ID[{}]，返回访问控制策略中配置的是否允许访问[{}]", ar.id, ar.isAccept);
            return ar.isAccept;
        }
        // 没有匹配到任何规则则直接允许访问
        log.debug("没有匹配到任何规则则直接允许访问");
        return true;
    }

    protected void checkDTO(SysArDTO dto) {
        if (StringUtils.isNotEmpty(dto.getEndIp()) && IpUtils.ipv4ToLong(dto.getStartIp()) > IpUtils.ipv4ToLong(dto.getEndIp())) {
            throw new ArgumentException("终止IP必须大于起始IP");
        }
        if (dto.getStartTime() != null && dto.getEndTime() != null && dto.getStartTime().isAfter(dto.getEndTime())) {
            throw new ArgumentException("终止时间必须大于起始时间");
        }
    }

    protected List<SysArEntity> getAvailableList() {
        return query(ar -> {
            var now = LocalDateTime.now();
            ar.enable().eq(true);
            // 不按开始时间过滤：未生效规则也加载进内存，由 checkIp 按 now 实时判定生效/过期
            ar.or(() -> {
                ar.endTime().ge(now);
                ar.endTime().isNull();
            });
        }).orderBy(ar -> ar.sort().asc()).toList();
    }

    protected void loadArList() {
        // 构建新的不可变快照后整体替换，读路径无锁
        arList = getAvailableList().stream().map(this::entityToAr).toList();
    }

    protected AR entityToAr(SysArEntity entity) {
        AR ar = new AR();
        ar.id = entity.getId();
        ar.startIp = IpUtils.ipv4ToLong(entity.getStartIp());
        if (StringUtils.isNotEmpty(entity.getEndIp())) {
            ar.endIp = IpUtils.ipv4ToLong(entity.getEndIp());
        }
        ar.startTime = entity.getStartTime() == null ? null : entity.getStartTime().toInstant(ZoneOffset.of("+8")).toEpochMilli();
        ar.endTime = entity.getEndTime() == null ? null : entity.getEndTime().toInstant(ZoneOffset.of("+8")).toEpochMilli();
        ar.isAccept = entity.getType().equals(PolicyType.ACCEPT);
        return ar;
    }
}
