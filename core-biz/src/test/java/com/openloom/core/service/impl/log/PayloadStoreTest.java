package com.openloom.core.service.impl.log;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.constant.FileSource;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 日志正文存储的钉子：UTF-8 字节阈值、正文经文件服务按来源保存与读取、过期按保留期回收、占用汇总
 */
class PayloadStoreTest {

    /**
     * 文件服务替身收到的保存记录
     *
     * @param id     文件ID
     * @param name   文件名
     * @param source 文件来源
     * @param expire 到期时间
     * @param data   文件内容
     */
    private record Saved(Long id, String name, String source, LocalDateTime expire, byte[] data) {
    }

    /**
     * 文件服务替身收到的删除调用
     *
     * @param source      文件来源
     * @param expireBefore 到期截止时间
     */
    private record DeleteCall(String source, LocalDateTime expireBefore) {
    }

    private final List<Saved> saves = new ArrayList<>();
    private final List<DeleteCall> deletes = new ArrayList<>();
    private final List<String> purges = new ArrayList<>();
    private long nextId = 100L;

    /**
     * 构造只返回指定阈值与保留天数的配置服务替身
     *
     * @param limit    阈值字节数，null 表示未配置
     * @param keepDays 日志保留天数，null 表示未配置
     * @return 配置服务替身
     */
    private static IConfigService configReturning(Integer limit, Integer keepDays) {
        return (IConfigService) Proxy.newProxyInstance(IConfigService.class.getClassLoader(),
                new Class<?>[]{IConfigService.class},
                (proxy, method, args) -> {
                    if (!"getInteger".equals(method.getName()) || args == null || args.length == 0) {
                        return null;
                    }
                    if (ConfigKey.LOG_PAYLOAD_LIMIT_BYTES.equals(args[0])) {
                        return limit;
                    }
                    return keepDays;
                });
    }

    /**
     * 文件服务替身：保存进内存并按到期时间模拟按来源删除
     *
     * @return 文件服务替身
     */
    private IFileService fakeFileService() {
        return (IFileService) Proxy.newProxyInstance(IFileService.class.getClassLoader(),
                new Class<?>[]{IFileService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        if (args != null && args.length == 5 && args[0] instanceof byte[] data) {
                            var id = nextId++;
                            saves.add(new Saved(id, (String) args[1], (String) args[3], (LocalDateTime) args[4], data));
                            yield id;
                        }
                        throw new UnsupportedOperationException(method.toString());
                    }
                    case "readBytes" -> {
                        Long fileId = (Long) args[0];
                        yield saves.stream().filter(s -> s.id().equals(fileId)).map(Saved::data).findFirst().orElse(null);
                    }
                    case "deleteFilesBySource" -> {
                        var source = (String) args[0];
                        var before = (LocalDateTime) args[1];
                        deletes.add(new DeleteCall(source, before));
                        var matched = saves.stream()
                                .filter(s -> source.equals(s.source()))
                                .filter(s -> before == null || (s.expire() != null && !s.expire().isAfter(before)))
                                .toList();
                        saves.removeAll(matched);
                        yield new IFileService.FileDeleteResult(matched.size(),
                                matched.stream().mapToLong(s -> s.data().length).sum());
                    }
                    case "deleteDeletedFilesBySource" -> {
                        purges.add(args[0] + ":" + args[1]);
                        yield 0;
                    }
                    default -> defaultValue(method.getReturnType());
                });
    }

    /**
     * 未显式打桩的方法返回类型默认值
     *
     * @param type 返回类型
     * @return 默认值
     */
    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0D;
        }
        return null;
    }

    private PayloadStore newStore(Integer limit, Integer keepDays) {
        var store = new PayloadStore();
        store.configService = configReturning(limit, keepDays);
        store.fileService = fakeFileService();
        return store;
    }

    private static String unzip(byte[] data) throws Exception {
        try (var in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static SysFileEntity file(Long id, Long pathId, LocalDateTime createTime) {
        var entity = new SysFileEntity();
        entity.setId(id);
        entity.setFilePathId(pathId);
        entity.setCreateTime(createTime);
        return entity;
    }

    @Test
    void limitFallsBackToDefaultWhenNotConfigured() {
        assertEquals(PayloadStore.DEFAULT_LIMIT_BYTES, newStore(null, null).limitBytes());
        assertEquals(PayloadStore.DEFAULT_LIMIT_BYTES, newStore(0, null).limitBytes());
        assertEquals(1024, newStore(1024, null).limitBytes());
    }

    @Test
    void thresholdAtUtf8ByteBoundary() {
        var store = newStore(null, null);
        int limit = 65536;
        //ASCII 每个字符 1 字节
        assertFalse(store.thresholdHit("a".repeat(limit), limit), "恰好等于阈值不应转存");
        assertTrue(store.thresholdHit("a".repeat(limit + 1), limit), "超过阈值 1 字节应转存");
        //中文每个字符 3 字节：65535 与 65538 分居阈值两侧
        assertFalse(store.thresholdHit("中".repeat(21845), limit), "65535 字节不应转存");
        assertTrue(store.thresholdHit("中".repeat(21846), limit), "65538 字节应转存");
        //混合：字符数未超阈值但字节数超阈值，必须走精确判定
        assertTrue(store.thresholdHit("a".repeat(65535) + "中", limit), "字符数不超但字节数超阈值时应转存");
        //空值与非法阈值
        assertFalse(store.thresholdHit(null, limit));
        assertFalse(store.thresholdHit("", limit));
        assertFalse(store.thresholdHit("任意内容", 0));
        //非 64KB 的阈值同样按字节判定
        assertFalse(store.thresholdHit("中".repeat(341), 1024), "1023 字节不应转存");
        assertTrue(store.thresholdHit("中".repeat(342), 1024), "1026 字节应转存");
    }

    @Test
    void thresholdAlwaysConsistentWithByteLength() {
        var store = newStore(null, null);
        var random = new Random(20261117L);
        char[] alphabet = "ab中文字符JSON{}[]\",:0123456789\n".toCharArray();
        for (int i = 0; i < 2000; i++) {
            int len = random.nextInt(500);
            var sb = new StringBuilder(len);
            for (int j = 0; j < len; j++) {
                sb.append(alphabet[random.nextInt(alphabet.length)]);
            }
            var text = sb.toString();
            int limit = random.nextInt(700) + 1;
            boolean expected = PayloadStore.bytesOf(text) > limit;
            assertEquals(expected, store.thresholdHit(text, limit),
                    "阈值为字符长度的粗判捷径不能改变按字节判定的结论，文本长度:" + len + ",阈值:" + limit);
        }
    }

    @Test
    void bytesOfCountsUtf8Bytes() {
        assertEquals(0, PayloadStore.bytesOf(null));
        assertEquals(0, PayloadStore.bytesOf(""));
        assertEquals(3, PayloadStore.bytesOf("中"));
        assertEquals(6, PayloadStore.bytesOf("中文"));
        assertEquals(4, PayloadStore.bytesOf("a中"));
    }

    @Test
    void writeSavesGzipThroughFileServiceWithSourceAndExpiry() throws Exception {
        var store = newStore(null, 7);
        var time = LocalDateTime.of(2026, 11, 17, 10, 30);
        var text = "{\"data\":\"日志正文\"},".repeat(20000);

        var fileId = store.write(PayloadStore.LogType.ACCESS, 123L, time, PayloadStore.Field.BODY, text);

        assertNotNull(fileId, "有租户上下文与文件服务时应返回正文文件ID");
        assertEquals(1, saves.size());
        var saved = saves.get(0);
        assertEquals(fileId, saved.id());
        assertEquals("log-payload-access-123-body.txt.gz", saved.name());
        assertEquals(FileSource.LOG_ACCESS, saved.source(), "正文文件必须标记为访问日志来源，不能混入文件管理列表");
        assertEquals(time.plusDays(7), saved.expire(), "到期时间取日志时间加该类日志的保留期");
        assertEquals(text, unzip(saved.data()), "保存内容必须是原文的 gzip，读取时能无损还原");
        assertTrue(saved.data().length * 3 < PayloadStore.bytesOf(text), "重复 JSON 经 gzip 后应显著小于原文");
        assertEquals(0, deletes.size(), "保存不应删除任何文件");
    }

    @Test
    void writeKeepsAttemptSeqInFileNameAndReadsBackEachAttempt() throws Exception {
        var store = newStore(null, 7);
        var time = LocalDateTime.of(2026, 11, 17, 9, 5);
        var first = store.write(PayloadStore.LogType.REQ, 9L, 0, time, PayloadStore.Field.BODY, "第一次请求体");
        var second = store.write(PayloadStore.LogType.REQ, 9L, 1, time, PayloadStore.Field.BODY, "第二次请求体");
        var third = store.write(PayloadStore.LogType.REQ, 9L, 2, time, PayloadStore.Field.RESULT, "第三次响应体");

        assertEquals("log-payload-req-9-0-body.txt.gz", saves.get(0).name(), "序号0的正文文件必须独立");
        assertEquals("log-payload-req-9-1-body.txt.gz", saves.get(1).name(), "序号1的正文文件必须独立");
        assertEquals("log-payload-req-9-2-result.txt.gz", saves.get(2).name(), "序号2的响应文件必须独立");
        assertNotEquals(first, second);
        assertNotEquals(second, third);

        assertEquals("第一次请求体", store.read(first), "每次尝试必须读回各自的正文，不能被后一次覆盖");
        assertEquals("第二次请求体", store.read(second));
        assertEquals("第三次响应体", store.read(third));
        assertNull(store.read(first + 1000), "不存在的文件ID应返回 null");
    }

    @Test
    void writeKeepsNullExpiryWhenKeepDaysNotConfigured() {
        var store = newStore(null, null);
        var fileId = store.write(PayloadStore.LogType.OP, 7L, LocalDateTime.of(2026, 11, 17, 8, 0),
                PayloadStore.Field.BODY, "正文");
        assertNotNull(fileId);
        assertNull(saves.get(0).expire(), "保留期未配置时正文文件永久保留");
    }

    @Test
    void writeDegradesToNullWhenFileServiceFails() {
        var store = newStore(null, 7);
        store.fileService = (IFileService) Proxy.newProxyInstance(IFileService.class.getClassLoader(),
                new Class<?>[]{IFileService.class},
                (proxy, method, args) -> {
                    throw new IllegalStateException("磁盘已满");
                });
        assertNull(store.write(PayloadStore.LogType.ACCESS, 1L, LocalDateTime.now(),
                PayloadStore.Field.BODY, "正文"), "保存失败必须返回 null，由调用方降级为未转存");
        assertNull(store.write(null, 1L, LocalDateTime.now(), PayloadStore.Field.BODY, "正文"));
        assertNull(store.write(PayloadStore.LogType.ACCESS, null, LocalDateTime.now(), PayloadStore.Field.BODY, "正文"));
        assertNull(store.write(PayloadStore.LogType.ACCESS, 1L, LocalDateTime.now(), PayloadStore.Field.BODY, null));
    }

    @Test
    void readReturnsNullForMissingOrBrokenFile() {
        var store = newStore(null, 7);
        assertNull(store.read(null));
        assertNull(store.read(9999L));
        saves.add(new Saved(5555L, "broken", FileSource.LOG_REQ, null, "not-gzip".getBytes(StandardCharsets.UTF_8)));
        assertNull(store.read(5555L), "损坏的正文文件应返回 null 而不是抛异常");
    }

    @Test
    void cleanExpiredDeletesOnlyExpiredBySource() {
        var store = newStore(null, 7);
        var now = LocalDateTime.now();
        store.write(PayloadStore.LogType.ACCESS, 1L, now, PayloadStore.Field.BODY, "未过期");
        store.write(PayloadStore.LogType.ACCESS, 2L, now.minusDays(10), PayloadStore.Field.BODY, "已过期");
        store.write(PayloadStore.LogType.OP, 3L, now.minusDays(10), PayloadStore.Field.BODY, "其它类型");

        var cleaned = store.cleanExpired(PayloadStore.LogType.ACCESS);

        assertEquals(1, cleaned.files());
        assertTrue(cleaned.bytes() > 0);
        assertEquals(FileSource.LOG_ACCESS, deletes.get(0).source());
        assertNotNull(deletes.get(0).expireBefore(), "按当前时间清理到期文件");
        assertEquals(2, saves.size(), "未过期的访问日志正文与其它类型正文必须保留");
        assertEquals(0, store.cleanExpired(null).files());
    }

    @Test
    void clearDeletesAllFilesOfType() {
        var store = newStore(null, 7);
        var now = LocalDateTime.now();
        store.write(PayloadStore.LogType.ACCESS, 1L, now, PayloadStore.Field.BODY, "a");
        store.write(PayloadStore.LogType.ACCESS, 2L, now.minusDays(1), PayloadStore.Field.RESULT, "b");
        store.write(PayloadStore.LogType.OP, 3L, now, PayloadStore.Field.BODY, "c");

        var cleared = store.clear(PayloadStore.LogType.ACCESS);

        assertEquals(2, cleared.files());
        assertNull(deletes.get(0).expireBefore(), "手动清空不按到期时间过滤");
        assertEquals(1, saves.size(), "清空访问日志正文不应影响操作日志的正文");
        assertEquals(0, store.clear(null).files());
    }

    @Test
    void purgeDeletedDelegatesDays() {
        var store = newStore(null, 7);
        assertEquals(0, store.purgeDeleted(PayloadStore.LogType.OP, 7));
        assertEquals(List.of(FileSource.LOG_OP + ":7"), purges);
        assertEquals(0, store.purgeDeleted(null, 7), "类型为空时不调用文件服务");
        assertEquals(1, purges.size());
    }

    @Test
    void summarizeCountsSharedPathOnce() {
        var base = LocalDateTime.of(2026, 11, 10, 8, 0);
        var files = List.of(
                file(1L, 1L, base),
                file(2L, 1L, base.plusDays(2)),
                file(3L, 2L, base.minusDays(1)));

        var stat = PayloadStore.summarize(files, Map.of(1L, 100L, 2L, 200L));

        assertEquals(3L, stat.files());
        assertEquals(300L, stat.bytes(), "同一物理路径被复用时磁盘占用只能计一次");
        assertEquals(base.minusDays(1).toLocalDate(), stat.oldest());
        assertEquals(new PayloadStore.StorageStat(0L, 0L, null), PayloadStore.summarize(List.of(), Map.of()));
    }

    @Test
    void storageReturnsEmptyForNullType() {
        assertEquals(new PayloadStore.StorageStat(0L, 0L, null), newStore(null, null).storage(null));
    }

    @Test
    void parseTypeAndFieldRejectUnknownValues() {
        assertEquals(PayloadStore.LogType.ACCESS, PayloadStore.parseType("access"));
        assertEquals(PayloadStore.LogType.OP, PayloadStore.parseType("op"));
        assertEquals(PayloadStore.LogType.REQ, PayloadStore.parseType("req"));
        assertNull(PayloadStore.parseType("unknown"));
        assertNull(PayloadStore.parseType(null));
        assertEquals(PayloadStore.Field.BODY, PayloadStore.parseField("body"));
        assertEquals(PayloadStore.Field.RESULT, PayloadStore.parseField("result"));
        assertNull(PayloadStore.parseField("other"));
        assertNull(PayloadStore.parseField(null));
    }

    @Test
    void formatSizeKeepsReadableUnits() {
        assertEquals("512B", PayloadStore.formatSize(512));
        assertEquals("1.0KB", PayloadStore.formatSize(1024));
        assertEquals("64.0KB", PayloadStore.formatSize(65536));
        assertEquals("1.0MB", PayloadStore.formatSize(1024L * 1024));
        assertEquals("1.00GB", PayloadStore.formatSize(1024L * 1024 * 1024));
    }

    @Test
    void tipExplainsStoredAndFailedStates() {
        assertTrue(PayloadStore.tip("请求体", 70000, true).contains("已转存为独立文件"));
        assertTrue(PayloadStore.tip("请求体", 70000, false).contains("未保留完整内容"));
    }
}
