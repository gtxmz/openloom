package com.openloom.core.service.impl.lock;

import com.openloom.common.utils.IdUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * H2 方言：会话级 LOCK_TIMEOUT（毫秒），MERGE KEY 幂等建行，FOR UPDATE 行锁
 */
public class H2DbLockDialect extends AbstractDbLockDialect {
    private static final String LOCK_ROW_SQL = "SELECT id FROM sys_db_lock WHERE lock_key = ? FOR UPDATE";
    private static final String ENSURE_ROW_SQL =
            "MERGE INTO sys_db_lock (id, lock_key, business_name, deleted, create_time) KEY(lock_key) VALUES (?, ?, ?, ?, ?)";
    private static final String WAIT_TIMEOUT_QUERY_SQL = "SELECT LOCK_TIMEOUT()";

    @Override
    public String name() {
        return "H2";
    }

    @Override
    public String applyWaitTimeout(Connection connection, int waitSeconds) throws SQLException {
        int saved = queryInt(connection, WAIT_TIMEOUT_QUERY_SQL);
        long millis = waitSeconds <= 0 ? Integer.MAX_VALUE : Math.min((long) waitSeconds * 1000L, Integer.MAX_VALUE);
        execute(connection, "SET LOCK_TIMEOUT " + millis);
        return String.valueOf(saved);
    }

    @Override
    public void doRestoreWaitTimeout(Connection connection, String saved) throws SQLException {
        execute(connection, "SET LOCK_TIMEOUT " + Math.max(0, Integer.parseInt(saved)));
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
        return error.getErrorCode() == 50200 || "HYT00".equals(error.getSQLState());
    }
}
