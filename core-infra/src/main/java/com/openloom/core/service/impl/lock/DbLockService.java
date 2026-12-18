package com.openloom.core.service.impl.lock;

import com.openloom.common.exception.LockException;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.lock.IDbLockService;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.utils.TaskUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 数据库行锁服务：在事务内通过 SELECT ... FOR UPDATE 锁定 sys_db_lock 对应行，
 * 事务提交/回滚时由数据库自动释放行锁，与业务事务原子一致
 */
@XSlf4j
@Component
public class DbLockService implements IDbLockService {
    /**
     * 锁表 lock_key 字段长度上限
     */
    private static final int MAX_LOCK_KEY_LENGTH = 255;

    /**
     * 当前线程当前事务已持有的锁键，用于同事务内重复加同一 key 时直接重入
     */
    private final ThreadLocal<Set<String>> heldKeys = ThreadLocal.withInitial(HashSet::new);

    @Transaction
    @Override
    public <T> T execute(String lockKey, String businessName, int waitSeconds, Supplier<T> action) {
        AssertUtils.notEmpty(lockKey, "数据库行锁的key不能为空");
        AssertUtils.notNull(action, "数据库行锁的业务回调不能为空");
        String scopedKey = LockKeySupport.dbLockKey(lockKey);
        if (scopedKey.length() > MAX_LOCK_KEY_LENGTH) {
            throw new LockException("数据库行锁的key长度不能超过" + MAX_LOCK_KEY_LENGTH + "，实际为" + scopedKey.length());
        }
        String lockName = StringUtils.isEmpty(businessName) ? scopedKey : businessName;
        Set<String> held = heldKeys.get();
        if (held.contains(scopedKey)) {
            //同一事务内同一连接已持有该行锁，重复加锁直接重入
            return action.get();
        }
        DbLockDialect dialect = resolveDialect();
        if (!TranUtils.inTrans()) {
            throw new LockException("数据库行锁必须在事务中执行");
        }
        DataSource dataSource = DbUtils.getDataSource();
        if (dataSource == null) {
            throw new LockException("未找到默认数据源，无法执行数据库行锁");
        }
        Connection connection;
        try {
            connection = TranUtils.getConnection(dataSource);
        } catch (SQLException e) {
            throw translate(dialect, e, lockName, scopedKey, dataSource);
        }
        String savedTimeout = null;
        try {
            try {
                savedTimeout = dialect.applyWaitTimeout(connection, waitSeconds);
                acquire(dialect, connection, scopedKey, lockName, waitSeconds);
            } catch (SQLException e) {
                throw translate(dialect, e, lockName, scopedKey, dataSource);
            }
            held.add(scopedKey);
            try {
                return action.get();
            } finally {
                held.remove(scopedKey);
                if (held.isEmpty()) {
                    heldKeys.remove();
                }
            }
        } finally {
            restoreTimeout(dialect, connection, savedTimeout);
        }
    }

    /**
     * 幂等建行并锁定，随后刷新持锁者信息；先建行再 SELECT ... FOR UPDATE：
     * 若先锁不存在的行，MySQL 会在唯一索引上留下 gap 锁，并发首次建同一行时双方各持 gap 锁再插入互相等待导致死锁
     */
    private void acquire(DbLockDialect dialect, Connection connection, String scopedKey, String lockName, int waitSeconds) throws SQLException {
        dialect.ensureRow(connection, scopedKey, lockName);
        if (!dialect.lockRow(connection, scopedKey, waitSeconds)) {
            throw new SQLException("锁表行创建后仍未查询到锁key：" + scopedKey);
        }
        String nodeId = ClusterUtils.isClusterMode() ? ClusterUtils.getNodeId() : null;
        dialect.updateHolder(connection, scopedKey, lockName, AuthSupport.getLoginId(), TaskUtils.getTaskName(), nodeId);
    }

    private DbLockDialect resolveDialect() {
        return DbLockDialect.resolve(DbUtils.getDbType(DbUtils.getEasyEntityQuery()));
    }

    private LockException translate(DbLockDialect dialect, SQLException error, String lockName, String scopedKey, DataSource dataSource) {
        if (dialect.isLockTimeout(error)) {
            DbLockDialect.Holder holder = dialect.holderInfo(dataSource, scopedKey);
            String message = LocalLockSupport.timeoutMessage(lockName,
                    holder == null ? null : holder.userId(),
                    holder == null ? null : holder.taskName());
            LockTimeoutException timeout = new LockTimeoutException(message);
            timeout.initCause(error);
            return timeout;
        }
        LockException exception = new LockException("数据库行锁执行失败：" + error.getMessage());
        exception.initCause(error);
        return exception;
    }

    private void restoreTimeout(DbLockDialect dialect, Connection connection, String savedTimeout) {
        if (savedTimeout == null) {
            return;
        }
        try {
            dialect.restoreWaitTimeout(connection, savedTimeout);
        } catch (Exception e) {
            //锁超时后部分数据库事务已中止，恢复 sql 失败不影响主异常传播
            log.warn("恢复数据库行锁等待超时设置失败[dialect={}]:{}", dialect.name(), e.getMessage());
        }
    }
}
