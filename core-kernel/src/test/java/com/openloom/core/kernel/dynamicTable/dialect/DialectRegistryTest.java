package com.openloom.core.kernel.dynamicTable.dialect;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 方言注册表与类型映射：内置全覆盖、新增假方言只加一个实现类即可生效（不改中心文件）
 */
class DialectRegistryTest {

    /**
     * 假方言：只声明 supportedDbTypes，验证「一个类即可接入」
     */
    static final class FakeDialect extends AbstractSqlDialect {
        @Override
        public Set<DynamicDatabase> supportedDbTypes() {
            return Set.of(DynamicDatabase.H2);
        }

        @Override
        public String quote(String name) {
            return "<fake:" + name + ">";
        }
    }

    @Test
    void builtinCoversAllEnumConstants() {
        assertTrue(Dialects.builtinCoversAll());
        for (var db : DynamicDatabase.values()) {
            assertNotNull(Dialects.of(db), "缺少方言实现：" + db);
        }
    }

    @Test
    void builtinOwnershipIsExclusive() {
        Map<DynamicDatabase, SqlDialect> owners = new HashMap<>();
        for (var dialect : Dialects.builtinDialects()) {
            for (var db : dialect.supportedDbTypes()) {
                assertEquals(null, owners.put(db, dialect), "数据库类型被多个内置方言声明：" + db);
            }
        }
        assertEquals(EnumSet.allOf(DynamicDatabase.class), EnumSet.copyOf(owners.keySet()));
    }

    @Test
    void fakeDialectTakesEffectWithoutTouchingCenterFile() {
        var fake = new FakeDialect();
        try {
            Dialects.register(fake);
            assertEquals("<fake:t>", DynamicDatabase.H2.quote("t"));
        } finally {
            Dialects.unregister(fake);
        }
        assertEquals("\"t\"", DynamicDatabase.H2.quote("t"));
    }

    @Test
    void columnTypeSpotChecksAcrossDialects() {
        var str = DynamicColumn.of("c", DynamicColumnKind.STRING).length(50);
        var dt = DynamicColumn.of("c", DynamicColumnKind.DATETIME).length(3);
        var dec = DynamicColumn.of("c", DynamicColumnKind.DECIMAL).length(12).scale(4);

        assertEquals("varchar(50)", DynamicDatabase.MYSQL.columnType(str));
        assertEquals("nvarchar2(50)", DynamicDatabase.ORACLE.columnType(str));
        assertEquals("nvarchar(50)", DynamicDatabase.SQLSERVER.columnType(str));
        assertEquals("text", DynamicDatabase.SQLITE.columnType(str));

        assertEquals("datetime(3)", DynamicDatabase.MYSQL.columnType(dt));
        assertEquals("DateTime64(3)", DynamicDatabase.CLICKHOUSE.columnType(dt));
        assertEquals("timestamp(6)", DynamicDatabase.DAMENG.columnType(dt));
        assertEquals("text", DynamicDatabase.SQLITE.columnType(dt));

        assertEquals("decimal(12,4)", DynamicDatabase.MYSQL.columnType(dec));
        assertEquals("numeric(12,4)", DynamicDatabase.KINGBASE.columnType(dec));
        assertEquals("number(12,4)", DynamicDatabase.ORACLE.columnType(dec));
        assertEquals("double", DynamicDatabase.TDENGINE.columnType(dec));
    }

    @Test
    void stringOverflowDegradesToLongText() {
        assertEquals("longtext", DynamicDatabase.MYSQL.columnType(DynamicColumn.of("c", DynamicColumnKind.STRING).length(16384)));
        assertEquals("clob", DynamicDatabase.ORACLE.columnType(DynamicColumn.of("c", DynamicColumnKind.STRING).length(4001)));
        assertEquals("clob(1048576)", DynamicDatabase.DB2.columnType(DynamicColumn.of("c", DynamicColumnKind.STRING).length(32673)));
        assertEquals("text", DynamicDatabase.POSTGRESQL.columnType(DynamicColumn.of("c", DynamicColumnKind.STRING).length(10485761)));
        // 无长度上限的方言不降级
        assertEquals("text", DynamicDatabase.SQLITE.columnType(DynamicColumn.of("c", DynamicColumnKind.STRING).length(100000)));
    }

    @Test
    void catalogSqlNullMeansJdbcFallback() {
        assertNull(DynamicDatabase.H2.listIndexesSql());
        assertNull(DynamicDatabase.SQLITE.tableCommentsSql());
        assertNull(DynamicDatabase.SQL92.listColumnTypesSql());
        assertNull(DynamicDatabase.CLICKHOUSE.listIndexesSql());
        assertNotNull(DynamicDatabase.MYSQL.listIndexesSql());
        assertNotNull(DynamicDatabase.SQLSERVER.tableCommentsSql());
    }
}
