package com.openloom.core.service.seed;

import java.util.Collection;
import java.util.Set;

/**
 * 种子数据写入服务契约：启动期种子/基线数据的增删改须经对应 Service 的方法完成，
 * 由 Service 负责写后的缓存失效、权限缓存维护与事件广播
 */
public interface ISeedImportService {

    /**
     * 本服务负责导入的种子实体类型（种子白名单表对应的实体）
     *
     * @return 实体类型集合
     */
    Set<Class<?>> seedEntityTypes();

    /**
     * 种子专用批量写入：仅插入不执行业务校验/加锁，调用方已开启事务；
     * 写后必须的缓存失效/事件广播由本方法注册到事务提交后执行（不要依赖 @CacheRemove 等 AOP 注解，启动期拦截器依赖尚未就绪）
     *
     * @param entityType 种子实体类型，必须是 {@link #seedEntityTypes()} 之一
     * @param rows       待插入的实体行
     * @return 插入影响行数
     */
    int importSeed(Class<?> entityType, Collection<?> rows);
}
