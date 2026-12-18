package com.openloom.core.service.impl.lock;

import com.openloom.common.utils.IdUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * SQLServer 方言：会话级 SET LOCK_TIMEOUT（毫秒，-1 无限），MERGE HOLDLOCK 幂等建行，UPDLOCK/ROWLOCK 行锁
 */
public class SqlServerDbLockDialect extends AbstractDbLockDialect {
    private static final String LOCK_ROW_SQL =
            "SELECT id FROM sys_db_lock WITH (UPDLOCK, ROWLOCK) WHERE lock_key = ?";
    private static final String ENSURE_ROW_SQL =
            "MERGE INTO sys_db_lock WITH (HOLDLOCK) AS t USING (VALUES (?)) AS s(lock_key) ON (t.lock_key = s.lock_key) "
                    + "WHEN NOT MATCHED THEN INSERT (id, lock_key, business_name, deleted, create_time) VALUES (?, ?, ?, ?, ?);";

    @Override
    public String name() {
        return "SQLServer";
    }

    @Override
    public String applyWaitTimeout(Connection connection, int waitSeconds) throws SQLException {
        int saved = queryInt(connection, "SELECT @@LOCK_TIMEOUT");
        long millis = waitSeconds <= 0 ? -1L : Math.min((long) waitSeconds * 1000L, Integer.MAX_VALUE);
        execute(connection, "SET LOCK_TIMEOUT " + millis);
        return String.valueOf(saved);
    }

    @Override
    public void doRestoreWaitTimeout(Connection connection, String saved) throws SQLException {
        execute(connection, "SET LOCK_TIMEOUT " + Integer.parseInt(saved));
    }

    @Override
    public String lockRowSql(int waitSeconds) {
        return LOCK_ROW_SQL;
    }

    @Override
    public void ensureRow(Connection connection, String lockKey, String businessName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(ENSURE_ROW_SQL)) {
            ps.setString(1, lockKey);
            ps.setLong(2, IdUtils.getId());
            ps.setString(3, lockKey);
            ps.setString(4, businessName);
            ps.setBoolean(5, false);
            ps.setTimestamp(6, now());
            ps.executeUpdate();
        }
    }

    @Override
    public String ensureRowSql() {
        return ENSURE_ROW_SQL;
    }

    @Override
    public boolean isDialectLockTimeout(SQLException error) {
        return error.getErrorCode() == 1222 || messageContains(error, "Lock request time out");
    }
}
