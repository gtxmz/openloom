package com.openloom.core.service.impl.lock;

import com.openloom.common.utils.IdUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Oracle / 达梦方言：语句级 FOR UPDATE WAIT n，MERGE 幂等建行；不设会话等待超时参数
 */
public class OracleDbLockDialect extends AbstractDbLockDialect {
    private static final String LOCK_ROW_SQL_PREFIX = "SELECT id FROM sys_db_lock WHERE lock_key = ? FOR UPDATE";
    private static final String ENSURE_ROW_SQL =
            "MERGE INTO sys_db_lock t USING (SELECT ? AS lock_key FROM dual) s ON (t.lock_key = s.lock_key) "
                    + "WHEN NOT MATCHED THEN INSERT (id, lock_key, business_name, deleted, create_time) VALUES (?, ?, ?, ?, ?)";

    @Override
    public String name() {
        return "Oracle/达梦";
    }

    @Override
    public String applyWaitTimeout(Connection connection, int waitSeconds) {
        return null;
    }

    @Override
    public void doRestoreWaitTimeout(Connection connection, String saved) {
        // 等待超时由 FOR UPDATE WAIT n 语句级控制，无需恢复会话设置
    }

    @Override
    public String lockRowSql(int waitSeconds) {
        return waitSeconds <= 0 ? LOCK_ROW_SQL_PREFIX : LOCK_ROW_SQL_PREFIX + " WAIT " + waitSeconds;
    }

    @Override
    public void ensureRow(Connection connection, String lockKey, String businessName) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(ENSURE_ROW_SQL)) {
            ps.setString(1, lockKey);
            ps.setLong(2, IdUtils.getId());
            ps.setString(3, lockKey);
            ps.setString(4, businessName);
            ps.setInt(5, 0);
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
        int code = error.getErrorCode();
        return code == 30006 || code == 54
                || messageContains(error, "ORA-30006", "ORA-00054", "锁等待超时", "锁超时", "lock wait timeout");
    }
}
