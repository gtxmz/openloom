package com.openloom.core.service.seed;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.insert.EntityInsertable;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.config.EasyQueryConfigType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * 种子导入公共支撑：服务索引、实现校验、批量插入口径
 */
public final class SeedImportSupport {
    private static final int BATCH_SIZE = 500;

    private SeedImportSupport() {
    }

    /**
     * 按 {@link ISeedImportService#seedEntityTypes()} 建立 实体类型 → 写入服务 的索引
     *
     * @param services 容器中的种子写入服务
     * @return 实体类型 → 写入服务 的映射
     */
    public static Map<Class<?>, ISeedImportService> index(Collection<? extends ISeedImportService> services) {
        Map<Class<?>, ISeedImportService> result = new HashMap<>();
        if (services == null) {
            return result;
        }
        for (var service : services) {
            if (service == null) {
                continue;
            }
            for (var entityType : service.seedEntityTypes()) {
                var existing = result.putIfAbsent(entityType, service);
                if (existing != null && existing != service) {
                    throw new IllegalStateException("种子实体[" + entityType.getName() + "]被多个服务重复认领："
                            + existing.getClass().getName() + "、" + service.getClass().getName());
                }
            }
        }
        return result;
    }

    /**
     * 获取种子实体对应的写入服务，缺少实现直接抛错（机制约束，防止回退为直写）
     *
     * @param index       实体类型 → 写入服务 的映射
     * @param entityClass 种子实体类型
     * @return 写入服务
     */
    public static ISeedImportService require(Map<Class<?>, ISeedImportService> index, Class<?> entityClass) {
        var service = index == null || entityClass == null ? null : index.get(entityClass);
        if (service == null) {
            throw new IllegalStateException("种子表[" + (entityClass == null ? "null" : entityClass.getSimpleName())
                    + "]对应的写入服务未实现 ISeedImportService");
        }
        return service;
    }

    /**
     * 种子批量插入：沿用原导入器口径（按 500 条分批、跳过审计字段自动填充以保留种子行自带值）
     *
     * @param db   实体查询对象
     * @param rows 待插入的实体行
     * @return 插入影响行数
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static long insertBatch(EasyEntityQuery db, Collection<?> rows) {
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        var config = Map.of(EasyQueryConfigType.IGNORE_AUDIT, true);
        long total = 0;
        for (Collection batch : ListUtils.splitList(new ArrayList<Object>(rows), BATCH_SIZE)) {
            EntityInsertable<?, ?> insertable = db.insertable(batch);
            total += insertable.batch().configure(c -> c.setConfigureArgument(config)).executeRows();
        }
        return total;
    }

    /**
     * 校验实体类型是否被当前服务认领
     *
     * @param service    种子写入服务
     * @param entityType 种子实体类型
     */
    public static void checkEntityType(ISeedImportService service, Class<?> entityType) {
        if (!service.seedEntityTypes().contains(entityType)) {
            throw new IllegalArgumentException(service.getClass().getName() + "不负责种子实体[" + entityType + "]");
        }
    }
}
