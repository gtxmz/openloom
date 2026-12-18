package com.openloom.core.service.impl.lock;

import com.openloom.common.exception.LockException;
import com.easy.query.solon.integration.option.DatabaseEnum;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;

/**
 * 数据库行锁方言：屏蔽各数据库在锁等待超时设置、幂等建行、行锁语句与超时异常识别上的差异；
 * 约定在当前事务绑定的连接上执行，锁表固定为 sys_db_lock
 */
public interface DbLockDialect {
    /**
     * 方言显示名，用于错误提示
     */
    String name();

    /**
     * 在当前事务连接上设置本次锁等待超时
     *
     * @param connection  事务绑定的连接
     * @param waitSeconds 等待秒数，小于或等于 0 表示无限等待
     * @return 需要恢复的原会话设置；方言无需恢复（如事务级设置或语句级等待）返回 null
     */
    String applyWaitTimeout(Connection connection, int waitSeconds) throws SQLException;

    /**
     * 恢复会话级锁等待超时设置
     *
     * @param connection 事务绑定的连接
     * @param saved      {@link #applyWaitTimeout} 返回的原值；null 时不执行
     */
    default void restoreWaitTimeout(Connection connection, String saved) throws SQLException {
        if (saved != null) {
            doRestoreWaitTimeout(connection, saved);
        }
    }

    /**
     * 执行恢复 SQL
     */
    void doRestoreWaitTimeout(Connection connection, String saved) throws SQLException;

    /**
     * 对指定锁键对应的锁表行加行锁，未命中返回 false
     */
    default boolean lockRow(Connection connection, String lockKey, int waitSeconds) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(lockRowSql(waitSeconds))) {
            ps.setString(1, lockKey);
            try (var rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * 行锁查询 SQL（参数为 lock_key）
     */
    String lockRowSql(int waitSeconds);

    /**
     * 幂等建行并锁定锁行：行不存在时插入，已存在时对其加排他锁（并发竞争时阻塞等待），不覆盖持锁者信息与业务字段
     */
    void ensureRow(Connection connection, String lockKey, String businessName) throws SQLException;

    /**
     * 幂等插入 SQL（用于单测断言）
     */
    String ensureRowSql();

    /**
     * 更新持锁者信息（各库通用 JDBC 参数绑定）
     */
    default void updateHolder(Connection connection, String lockKey, String businessName,
                              Long holderUserId, String holderTaskName, String nodeId) throws SQLException {
        String sql = "UPDATE sys_db_lock SET business_name = ?, holder_user_id = ?, holder_task_name = ?, node_id = ?, locked_at = ? WHERE lock_key = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, businessName);
            if (holderUserId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, holderUserId);
            }
            ps.setString(3, holderTaskName);
            ps.setString(4, nodeId);
            ps.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now()));
            ps.setString(6, lockKey);
            ps.executeUpdate();
        }
    }

    /**
     * 判断单个数据库异常是否为锁等待超时
     */
    boolean isDialectLockTimeout(SQLException error);

    /**
     * 持锁方信息，用于锁等待超时提示
     *
     * @param userId   持锁人ID
     * @param taskName 持锁定时任务名
     * @param nodeId   持锁节点ID（集群模式）
     */
    record Holder(Long userId, String taskName, String nodeId) {
    }

    /**
     * 锁等待超时时查询持锁方信息：必须用独立连接读取，才能看到持锁事务尚未提交的 holder 信息；
     * 方言不支持或不支持脏读时返回 null，超时提示退化为“其他用户”
     *
     * @param dataSource 数据源
     * @param lockKey    最终锁键
     * @return 持锁方信息；无信息返回 null
     */
    default Holder holderInfo(DataSource dataSource, String lockKey) {
        return null;
    }

    /**
     * 判断异常（含 cause 链与 SQLException.nextException 链）是否为锁等待超时
     */
    default boolean isLockTimeout(Throwable error) {
        int guard = 0;
        for (Throwable current = error; current != null && guard++ < 32; current = current.getCause()) {
            if (current instanceof SQLException sqlException) {
                for (SQLException next = sqlException; next != null && guard++ < 32; next = next.getNextException()) {
                    if (isDialectLockTimeout(next)) {
                        return true;
                    }
                }
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /**
     * 按 easy-query 数据库类型解析方言；不支持的库抛出明确异常
     */
    static DbLockDialect resolve(DatabaseEnum type) {
        if (type == null || type == DatabaseEnum.UNKNOWN) {
            throw new LockException("无法识别当前数据库类型，@DbLock数据库行锁不可用");
        }
        return switch (type) {
            case MYSQL -> new MysqlDbLockDialect();
            case H2 -> new H2DbLockDialect();
            case PGSQL, KINGBASE_ES, GAUSS_DB -> new PgDbLockDialect();
            case ORACLE, DAMENG -> new OracleDbLockDialect();
            case MSSQL, MSSQL_ROW_NUMBER -> new SqlServerDbLockDialect();
            default -> throw new LockException("当前数据库[" + type + "]不支持@DbLock数据库行锁，仅支持MySQL、H2、PostgreSQL/Kingbase、Oracle/达梦、SQLServer");
        };
    }
}
