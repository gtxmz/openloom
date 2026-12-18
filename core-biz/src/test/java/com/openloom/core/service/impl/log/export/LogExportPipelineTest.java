package com.openloom.core.service.impl.log.export;

import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.log.LogExportTokenPayload;
import com.openloom.core.service.cache.ICacheService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 进程日志导出核心流水线：定位、行头解析、事件读取、归并与一次性令牌校验
 */
class LogExportPipelineTest {
    @TempDir
    Path tmp;

    private static String header(String level, String time, String msg) {
        return level + " " + time + " #1 --- [t] [trace][x.Y]: " + msg;
    }

    private static LogEvent event(long time, Path tmp, String... lines) throws IOException {
        var event = new LogEvent(time, tmp);
        for (var line : lines) {
            event.addLine(line.getBytes(StandardCharsets.UTF_8));
        }
        return event;
    }

    @Test
    void locatorListsAllAndFiltersByDateWindow() throws IOException {
        var today = LogExportDates.today();
        var old = today.minusDays(5);
        var target = today.minusDays(2);
        var active = tmp.resolve("openloom.log");
        Files.writeString(active, "active");
        Files.writeString(tmp.resolve("openloom_" + old + "_0.log.gz"), "x");
        Files.writeString(tmp.resolve("openloom_" + target + "_1.log.gz"), "x");
        Files.writeString(tmp.resolve("openloom_" + target + "_0.log.gz"), "x");
        Files.writeString(tmp.resolve("other_" + target + "_0.log.gz"), "x");
        var regex = "^openloom_(\\d{4}-\\d{2}-\\d{2})_(\\d+)\\.log\\.gz$";
        var locator = new LogFileLocator(new LogFileLocator.LogLocation(active, ".log.gz", regex));

        var all = locator.listAll();
        assertEquals(4, all.size());
        assertEquals("openloom_" + old + "_0.log.gz", all.get(0).fileName());
        assertEquals("openloom_" + target + "_0.log.gz", all.get(1).fileName());
        assertEquals("openloom_" + target + "_1.log.gz", all.get(2).fileName());
        assertFalse(all.get(0).active());
        assertTrue(all.get(3).active(), "活动文件应排在最后");

        var range = locator.listForRange(today.minusDays(3), today.minusDays(2));
        assertEquals(2, range.size());
        assertEquals("openloom_" + target + "_0.log.gz", range.get(0).fileName());
        assertEquals("openloom_" + target + "_1.log.gz", range.get(1).fileName());

        var todayRange = locator.listForRange(today, today);
        assertTrue(todayRange.stream().anyMatch(LogFileLocator.LogFileRef::active),
                "活动文件应落在含今天的日期窗口内");

        var exact = locator.listForExactRange(today.minusDays(3), today.minusDays(2));
        assertEquals(2, exact.size());
        assertTrue(exact.stream().noneMatch(LogFileLocator.LogFileRef::active),
                "精确范围不含今天时不应包含活动文件");
        var exactToday = locator.listForExactRange(today, today);
        assertEquals(1, exactToday.size());
        assertTrue(exactToday.get(0).active(), "精确范围包含今天时应包含活动文件");
        assertTrue(LogFileLocator.uncompressedSize(new LogFileLocator.LogFileRef(
                active, "openloom.log", true, null, 0)) > 0);
    }

    @Test
    void readerGroupsHeaderAndContinuationLines() throws IOException {
        var file = tmp.resolve("a.log");
        var content = header("INFO", "2026-12-14 10:00:00.000", "first") + "\n"
                + "  continuation\n"
                + header("ERROR", "2026-12-14 10:00:01.000", "second") + "\n";
        Files.writeString(file, content);
        var ref = new LogFileLocator.LogFileRef(file, "a.log", false, LocalDate.of(2026, 12, 14), 0);
        var events = new ArrayList<LogEvent>();
        var it = LogEventReader.open(ref, tmp);
        while (it.hasNext()) {
            events.add(it.next());
        }
        assertEquals(2, events.size());
        assertEquals(2, events.get(0).lineCount());
        assertEquals(1, events.get(1).lineCount());
        assertTrue(events.get(1).timeMillis() > events.get(0).timeMillis());
        var out = new ByteArrayOutputStream();
        events.get(0).writeTo(out, "[n1] ");
        var text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.startsWith("[n1] INFO "));
        assertTrue(text.contains("[n1]   continuation\n"));
        events.forEach(LogEvent::close);
    }

    @Test
    void readerHandlesGzipAndSpillAndTruncation() throws IOException {
        var gz = tmp.resolve("b.log.gz");
        var raw = (header("WARN", "2026-12-14 11:00:00.000", "zip") + "\n").getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(gz))) {
            out.write(raw);
        }
        var ref = new LogFileLocator.LogFileRef(gz, "b.log.gz", false, LocalDate.of(2026, 12, 14), 0);
        var it = LogEventReader.open(ref, tmp);
        assertTrue(it.hasNext());
        var event = it.next();
        assertEquals(1, event.lineCount());
        assertFalse(it.hasNext());
        event.close();

        try (var spilled = new LogEvent(1L, tmp)) {
            for (int i = 0; i < LogEvent.SPILL_LINES + 2; i++) {
                spilled.addLine(("line-" + i).getBytes(StandardCharsets.UTF_8));
            }
            assertNotNull(spilled.spillFile(), "达到溢写行数应落临时文件");
            var out = new ByteArrayOutputStream();
            spilled.writeTo(out, "[p] ");
            var text = out.toString(StandardCharsets.UTF_8);
            assertTrue(text.startsWith("[p] line-0\n"));
            assertTrue(text.contains("[p] line-" + (LogEvent.SPILL_LINES + 1) + "\n"));
        }
    }

    @Test
    void mergerOrdersByTimeAndNodeIdAndFiltersRange() throws IOException {
        var a1 = event(100, tmp, "a1");
        var a2 = event(300, tmp, "a2");
        var b1 = event(100, tmp, "b1");
        var b2 = event(200, tmp, "b2");
        var inputs = List.of(
                new LogEventMerger.NodeInput("node-b", List.<LogEvent>of(b1, b2).iterator()),
                new LogEventMerger.NodeInput("node-a", List.<LogEvent>of(a1, a2).iterator()));
        var merged = LogEventMerger.mergeNodes(inputs, 50, 250);
        var order = new ArrayList<String>();
        while (merged.hasNext()) {
            var ne = merged.next();
            var out = new ByteArrayOutputStream();
            ne.event().writeTo(out, null);
            order.add(ne.nodeId() + ":" + out.toString(StandardCharsets.UTF_8).trim());
            ne.event().close();
        }
        assertEquals(List.of("node-a:a1", "node-b:b1", "node-b:b2"), order);

        var reordered = LogEventMerger.reorder(
                new ArrayList<>(List.of(event(100, tmp, "x"), event(300, tmp, "z"), event(200, tmp, "y"))).iterator(),
                300, 10);
        var times = new ArrayList<Long>();
        while (reordered.hasNext()) {
            var e = reordered.next();
            times.add(e.timeMillis());
            e.close();
        }
        assertEquals(List.of(100L, 200L, 300L), times);
    }

    private static ICacheService memoryCache() {
        var map = new ConcurrentHashMap<String, String>();
        return (ICacheService) Proxy.newProxyInstance(ICacheService.class.getClassLoader(),
                new Class<?>[]{ICacheService.class}, (proxy, method, args) -> {
                    if ("getAndRemove".equals(method.getName())) {
                        return map.remove(String.valueOf(args[0]));
                    }
                    if ("store".equals(method.getName())) {
                        var value = args[1] == null ? "" : JsonUtils.serialize(args[1]);
                        map.put(String.valueOf(args[0]), value);
                        return null;
                    }
                    return null;
                });
    }

    private static void inject(Object target, String field, Object value) throws Exception {
        var type = target.getClass();
        while (type != null) {
            try {
                var f = type.getDeclaredField(field);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(field);
    }

    private static final class TestNodeService extends LogFileExportNodeService {
        @Override
        protected String locatorNodeId() {
            return "node-a";
        }

        @Override
        protected String resolveClientIp(org.noear.solon.core.handle.Context ctx) {
            return "10.0.0.1";
        }
    }

    @Test
    void nodeTokenIsOneTimeAndBoundToNodeAndIp() throws Exception {
        var service = new TestNodeService();
        inject(service, "cacheService", memoryCache());
        var token = service.issueToken(7L, "node-a", "10.0.0.1");
        var payload = service.consumeToken(token, null);
        assertEquals(7L, payload.getTaskId());
        assertThrows(NotAllowedException.class, () -> service.consumeToken(token, null), "令牌只能消费一次");

        var expired = service.issueToken(8L, "node-a", "10.0.0.1");
        var expiredKey = com.openloom.common.constant.CacheKey.LOG_FILE_EXPORT_TOKEN + expired;
        var cache = memoryCache();
        var p = new LogExportTokenPayload();
        p.setTaskId(8L);
        p.setNodeId("node-a");
        p.setIp("10.0.0.1");
        p.setExpireAt(System.currentTimeMillis() - 1000);
        cache.store(expiredKey, p, 10);
        inject(service, "cacheService", cache);
        assertThrows(NotAllowedException.class, () -> service.consumeToken(expired, null));
    }
}
