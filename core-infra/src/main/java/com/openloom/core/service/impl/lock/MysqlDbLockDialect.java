package com.openloom.core.service.impl.lock;

import com.openloom.common.utils.IdUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * MySQL 方言：会话级 innodb_lock_wait_timeout（秒），ON DUPLICATE KEY UPDATE 幂等建行并加行锁，FOR UPDATE 行锁
 */
public class MysqlDbLockDialect extends AbstractDbLockDialect {
    private static final String LOCK_ROW_SQL = "SELECT id FROM sys_db_lock WHERE lock_key = ? FOR UPDATE";
    /**
     * 不能使用 INSERT IGNORE：重复键冲突时它只拿 S 锁，并发事务随后升级 X 锁会互相等待（1213）；
     * ON DUPLICATE KEY UPDATE 空更新直接获取 X 行锁，竞争事务在行锁上排队等待
     */
    private static final String ENSURE_ROW_SQL =
            "INSERT INTO sys_db_lock (id, lock_key, business_name, deleted, create_time) VALUES (?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE lock_key = lock_key";
    /**
     * 读取持锁方信息：持锁事务未提交，普通读看不到，需在自动提交的独立连接上以 READ UNCOMMITTED 脏读；
     * SET TRANSACTION 不带作用域只影响下一条自动提交语句，不污染连接池连接的会话隔离级别
     */
    static final String HOLDER_QUERY_SQL =
            "SELECT holder_user_id, holder_task_name, node_id FROM sys_db_lock WHERE lock_key = ?";
    private static final String DIRTY_READ_SQL = "SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED";
    /**
     * innodb_lock_wait_timeout 上限（年），time<=0 时按无限等待处理
     */
    private static final int MAX_WAIT_SECONDS = 31536000;

    @Override
    public String name() {
        return "MySQL";
    }

    @Override
    public String applyWaitTimeout(Connection connection, int waitSeconds) throws SQLException {
        int saved = queryInt(connection, "SELECT @@SESSION.innodb_lock_wait_timeout");
        int timeout = waitSeconds <= 0 ? MAX_WAIT_SECONDS : Math.min(waitSeconds, MAX_WAIT_SECONDS);
        execute(connection, "SET SESSION innodb_lock_wait_timeout = " + timeout);
        return String.valueOf(saved);
    }

    @Override
    public void doRestoreWaitTimeout(Connection connection, String saved) throws SQLException {
        execute(connection, "SET SESSION innodb_lock_wait_timeout = " + Math.max(1, Integer.parseInt(saved)));
    }

    @Override
    public String lockRowSql(int waitSeconds) {
        return LOCK_ROW_SQL;
    }

    @Override
    public void ensureRow(Connection connection, String lockKey, String businessName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(ENSURE_ROW_SQL)) {
            ps.setLong(1, IdUtils.getId());
            ps.setString(2, lockKey);
            ps.setString(3, businessName);
            ps.setBoolean(4, false);
            ps.setTimestamp(5, now());
            ps.executeUpdate();
        }
    }

    @Override
    public String ensureRowSql() {
        return ENSURE_ROW_SQL;
    }

    @Override
    public boolean isDialectLockTimeout(SQLException error) {
        return error.getErrorCode() == 1205 || messageContains(error, "Lock wait timeout");
    }

    @Override
    public Holder holderInfo(DataSource dataSource, String lockKey) {
        try (Connection connection = dataSource.getConnection()) {
            boolean originalAutoCommit = connection.getAutoCommit();
            if (!originalAutoCommit) {
                connection.setAutoCommit(true);
            }
            try {
                execute(connection, DIRTY_READ_SQL);
                try (PreparedStatement ps = connection.prepareStatement(HOLDER_QUERY_SQL)) {
                    ps.setString(1, lockKey);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            return null;
                        }
                        long holderUserId = rs.getLong(1);
                        Long userId = rs.wasNull() ? null : holderUserId;
                        return new Holder(userId, rs.getString(2), rs.getString(3));
                    }
                }
            } finally {
                if (!originalAutoCommit) {
                    connection.setAutoCommit(false);
                }
            }
        } catch (Exception e) {
            //查询持锁方失败不能影响原锁超时异常传播
            return null;
        }
    }
}
