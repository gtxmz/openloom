package com.openloom.core.service.impl.log.export;

import com.openloom.core.domain.log.LogExportStage;
import com.openloom.core.domain.log.LogExportTaskDTO;
import com.openloom.core.domain.log.LogExportTaskStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 导出压缩包写入与任务进度百分比计算
 */
class LogExportZipAndDtoTest {
    @TempDir
    Path tmp;

    @Test
    void singleZipKeepsGzStoredAndLogDeflated() throws Exception {
        var gz = tmp.resolve("openloom_2026-12-13_0.log.gz");
        var log = tmp.resolve("openloom.log");
        Files.writeString(gz, "gz-content");
        Files.writeString(log, "log-content");
        var files = List.of(
                new LogFileLocator.LogFileRef(gz, gz.getFileName().toString(), false, LocalDate.of(2026, 12, 13), 0),
                new LogFileLocator.LogFileRef(log, log.getFileName().toString(), true, null, 0));
        var zip = tmp.resolve("single.zip");
        LogExportZipWriter.writeSingle(zip, files);
        try (var zf = new ZipFile(zip.toFile())) {
            var gzEntry = zf.getEntry("openloom_2026-12-13_0.log.gz");
            var logEntry = zf.getEntry("openloom.log");
            assertNotNull(gzEntry);
            assertNotNull(logEntry);
            assertEquals(ZipEntry.STORED, gzEntry.getMethod());
            assertEquals(ZipEntry.DEFLATED, logEntry.getMethod());
            assertEquals("gz-content", new String(zf.getInputStream(gzEntry).readAllBytes(), StandardCharsets.UTF_8));
            assertEquals("log-content", new String(zf.getInputStream(logEntry).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void clusterZipWritesSingleMergedEntry() throws IOException {
        var zip = tmp.resolve("cluster.zip");
        LogExportZipWriter.writeCluster(zip, "openloom-logs-2026-12-13_2026-12-14.log",
                out -> out.write("[node-a] hello\n[node-b] world\n".getBytes(StandardCharsets.UTF_8)));
        try (var zf = new ZipFile(zip.toFile())) {
            var entries = zf.entries();
            assertTrue(entries.hasMoreElements());
            var entry = entries.nextElement();
            assertFalse(entries.hasMoreElements());
            assertEquals("openloom-logs-2026-12-13_2026-12-14.log", entry.getName());
            assertEquals("[node-a] hello\n[node-b] world\n",
                    new String(zf.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void percentIsMonotonicAndCapped() {
        assertEquals(0, LogExportTaskDTO.computePercent(LogExportTaskStatus.RUNNING, LogExportStage.PREPARING, 10, 100));
        assertEquals(0, LogExportTaskDTO.computePercent(LogExportTaskStatus.RUNNING, LogExportStage.MERGING, 0, 0));
        assertEquals(50, LogExportTaskDTO.computePercent(LogExportTaskStatus.RUNNING, LogExportStage.MERGING, 50, 100));
        assertEquals(94, LogExportTaskDTO.computePercent(LogExportTaskStatus.RUNNING, LogExportStage.MERGING, 100, 100));
        assertEquals(95, LogExportTaskDTO.computePercent(LogExportTaskStatus.RUNNING, LogExportStage.SAVING, 100, 100));
        assertEquals(100, LogExportTaskDTO.computePercent(LogExportTaskStatus.DONE, LogExportStage.DONE, 0, 0));
        assertEquals(0, LogExportTaskDTO.computePercent(LogExportTaskStatus.FAILED, LogExportStage.FAILED, 100, 100));
    }
}
