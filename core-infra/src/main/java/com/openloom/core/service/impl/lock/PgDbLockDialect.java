package com.openloom.core.service.impl.lock;

import com.openloom.common.utils.IdUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * PostgreSQL / Kingbase / GaussDB 方言：事务级 SET LOCAL lock_timeout，ON CONFLICT DO UPDATE 幂等建行并加行锁，FOR UPDATE 行锁
 */
public class PgDbLockDialect extends AbstractDbLockDialect {
    private static final String LOCK_ROW_SQL = "SELECT id FROM sys_db_lock WHERE lock_key = ? FOR UPDATE";
    /**
     * DO NOTHING 在冲突时不锁行且冲突等待不受 lock_timeout 控制，DO UPDATE 空更新直接获取行锁并受 lock_timeout 约束
     */
    private static final String ENSURE_ROW_SQL =
            "INSERT INTO sys_db_lock (id, lock_key, business_name, deleted, create_time) VALUES (?, ?, ?, ?, ?) "
                    + "ON CONFLICT (lock_key) DO UPDATE SET lock_key = EXCLUDED.lock_key";

    @Override
    public String name() {
        return "PostgreSQL";
    }

    @Override
    public String applyWaitTimeout(Connection connection, int waitSeconds) throws SQLException {
        String saved = queryString(connection, "SHOW lock_timeout");
        String value = waitSeconds <= 0 ? "0" : Math.min((long) waitSeconds * 1000L, Integer.MAX_VALUE) + "ms";
        execute(connection, "SET LOCAL lock_timeout = '" + value + "'");
        return saved;
    }

    @Override
    public void doRestoreWaitTimeout(Connection connection, String saved) throws SQLException {
        execute(connection, "SET LOCAL lock_timeout = '" + saved.replace("'", "''") + "'");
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
        String sqlState = error.getSQLState();
        return "57014".equals(sqlState) || "55P03".equals(sqlState)
                || messageContains(error, "lock timeout", "canceling statement due to lock timeout");
    }
}
