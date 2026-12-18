package com.openloom.core.service.impl.file;

import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.file.SysFilePathEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件表启动同步覆盖自检：统一文件服务 {@link DefaultFileService} 必须声明三张文件表，
 * 与 core 侧 TableSyncCoverageTest 的豁免口径闭环。
 */
class DefaultFileSyncCoverageTest {

    @Test
    void defaultFileServiceCoversAllFileEntities() {
        assertTrue(TableSyncProvider.class.isAssignableFrom(DefaultFileService.class),
                "DefaultFileService 必须实现 TableSyncProvider，否则文件表不会参与启动同步");

        Set<String> tables = Arrays.stream(DefaultFileService.SYNC_TABLES)
                .map(Class::getName)
                .collect(Collectors.toSet());
        Set<String> expected = Set.of(
                SysFileEntity.class.getName(),
                SysFilePathEntity.class.getName(),
                SysFileContextEntity.class.getName());
        assertEquals(expected, tables, "DefaultFileService.SYNC_TABLES 必须恰为三张文件表");
    }
}
