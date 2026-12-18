package com.openloom.core.domain.lock;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.lock.proxy.SysDbLockEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 数据库行锁表：每个锁键一行，@DbLock 通过 SELECT ... FOR UPDATE 锁定对应行实现事务级互斥；
 * 不继承 CompEntity，租户由 lock_key 前缀隔离，避免无租户上下文时自动过滤与插入问题
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_db_lock", comment = "数据库行锁")
@TableIndex(name = "uk_sys_db_lock_key", fields = {"lockKey"}, unique = true, comment = "锁key唯一")
@EasyAlias("dbLock")
@EntityFileProxy
@FieldNameConstants
public class SysDbLockEntity extends Entity implements ProxyEntityAvailable<SysDbLockEntity, SysDbLockEntityProxy> {
    /**
     * 锁key（含租户前缀，与@Lock的租户规则一致）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, notNull = BoolDefault.TRUE, comment = "锁key")
    private String lockKey;
    /**
     * 业务名，用于锁等待超时提示
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 128, comment = "业务名")
    private String businessName;
    /**
     * 持锁用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "持锁用户ID")
    private Long holderUserId;
    /**
     * 持锁任务名称（定时任务场景）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "持锁任务名称")
    private String holderTaskName;
    /**
     * 持锁节点ID
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "持锁节点ID")
    private String nodeId;
    /**
     * 最近一次获取锁的时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最近一次获取锁的时间")
    private LocalDateTime lockedAt;
}
