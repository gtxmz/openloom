package com.openloom.core.service.impl.bizData;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.openloom.core.service.impl.bizData.BizChangeLogStore;

/**
 * 变更日志分片路由的纯函数测试：分片键必须取数据行的创建时间——路由错了日志会落进别的年表，读取时永久丢失
 */
class BizChangeLogStoreTest {

    @Test
    void shardTableUsesRowCreateTimeYear() {
        //分片键是数据行的创建时间，不是日志写入时间：2024 年创建的行哪怕 2027 年才被编辑，日志也落 _2024
        assertEquals("sys_biz_data_change_log_2024",
                BizChangeLogStore.shardTable(LocalDateTime.of(2024, 12, 31, 23, 59)));
    }

    @Test
    void shardKeyReadsLocalDateTime() {
        var time = LocalDateTime.of(2026, 9, 7, 10, 0);
        assertEquals(time, BizChangeLogStore.shardKeyOf(Map.of("create_time", time), "create_time"));
    }

    @Test
    void shardKeyReadsSqlTimestamp() {
        var time = LocalDateTime.of(2026, 9, 7, 10, 0);
        assertEquals(time, BizChangeLogStore.shardKeyOf(Map.of("create_time", Timestamp.valueOf(time)), "create_time"));
    }

    @Test
    void shardKeyOfMissingRowOrColumnIsNull() {
        assertNull(BizChangeLogStore.shardKeyOf(null, "create_time"));
        assertNull(BizChangeLogStore.shardKeyOf(Map.of(), "create_time"));
    }
}
