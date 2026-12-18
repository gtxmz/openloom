package com.openloom.core.service.impl.log;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.constant.FileSource;
import com.openloom.core.domain.file.SysFileEntity;
import com.openloom.core.domain.file.SysFilePathEntity;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 日志大正文存储：超过阈值的请求体/响应体 gzip 后交给文件服务保存，日志行只记录文件ID。
 * <p>正文文件与附件走同一条存储链路，到期时间取对应日志的保留期，由文件服务的过期清理统一回收。</p>
 */
@Component
@XSlf4j
public class PayloadStore {
    /**
     * 未配置阈值时的默认值（64KB）
     */
    public static final int DEFAULT_LIMIT_BYTES = 65536;
    /**
     * 同时进行正文压缩与保存的并发上限，超出后调用方降级为只存摘要
     */
    private static final int MAX_CONCURRENT_WRITES = 8;
    /**
     * 在线读取单文件解压后的字符数上限（64M 字符），超出不返回，避免高压缩比文件撑爆内存
     */
    private static final long MAX_READ_CHARS = 64L * 1024 * 1024;

    /**
     * 写入并发许可
     */
    private final Semaphore writePermits = new Semaphore(MAX_CONCURRENT_WRITES);
    /**
     * 配置服务，用于运行时读取阈值与日志保留期
     */
    @Inject
    protected IConfigService configService;
    /**
     * 文件服务，正文文件的保存、读取与回收统一走这里
     */
    @Inject
    protected IFileService fileService;
    /**
     * 主库连接，用于正文文件占用统计
     */
    @Inject
    protected EasyEntityQuery masterDb;
    /**
     * 配置文件中的阈值（字节）
     */
    @Inject("${" + ConfigKey.LOG_PAYLOAD_LIMIT_BYTES + ":" + DEFAULT_LIMIT_BYTES + "}")
    protected int defaultLimitBytes;

    /**
     * 日志类型，决定正文文件的来源标记与保留期
     */
    @Getter
    public enum LogType {
        /**
         * 访问日志
         */
        ACCESS("access", FileSource.LOG_ACCESS, ConfigKey.ACCESS_LOG_EXP, 0),
        /**
         * 操作日志
         */
        OP("op", FileSource.LOG_OP, ConfigKey.OPERATION_LOG_EXP, 0),
        /**
         * 请求外部接口日志
         */
        REQ("req", FileSource.LOG_REQ, ConfigKey.REQ_LOG_EXP, 0),
        /**
         * MCP 工具调用日志
         */
        MCP("mcp", FileSource.LOG_MCP, ConfigKey.MCP_LOG_EXP, 0),
        /**
         * 数据流运行样例正文：保留期跟随运行记录，另加缓冲先删记录后删文件
         */
        DF("df", FileSource.LOG_DF, ConfigKey.DATAFLOW_RUN_EXP, 7);

        /**
         * 日志类型名
         */
        private final String dir;
        /**
         * 文件来源标记
         */
        private final String source;
        /**
         * 保留期配置键
         */
        private final String keepDaysKey;
        /**
         * 在保留期之外额外保留的天数：确保正文文件的到期晚于记录的清理
         */
        private final int bufferDays;

        LogType(String dir, String source, String keepDaysKey, int bufferDays) {
            this.dir = dir;
            this.source = source;
            this.keepDaysKey = keepDaysKey;
            this.bufferDays = bufferDays;
        }
    }

    /**
     * 正文中的字段
     */
    @Getter
    public enum Field {
        /**
         * 请求体
         */
        BODY("body"),
        /**
         * 响应体
         */
        RESULT("result");

        /**
         * 字段名后缀
         */
        private final String suffix;

        Field(String suffix) {
            this.suffix = suffix;
        }
    }

    /**
     * 按类型名解析日志类型
     *
     * @param type 类型名，即 access/op/req
     * @return 日志类型，无法识别时返回 null
     */
    public static LogType parseType(String type) {
        if (type == null) {
            return null;
        }
        for (LogType logType : LogType.values()) {
            if (logType.dir.equals(type)) {
                return logType;
            }
        }
        return null;
    }

    /**
     * 按字段名解析正文中的字段
     *
     * @param field 字段名，即 body/result
     * @return 字段，无法识别时返回 null
     */
    public static Field parseField(String field) {
        if (field == null) {
            return null;
        }
        for (Field f : Field.values()) {
            if (f.suffix.equals(field)) {
                return f;
            }
        }
        return null;
    }

    /**
     * 正文文件占用统计
     *
     * @param bytes  总字节数
     * @param files  文件数
     * @param oldest 最早的文件日期，没有文件时为 null
     */
    public record StorageStat(long bytes, long files, LocalDate oldest) {
    }

    /**
     * 正文文件清理结果
     *
     * @param files 删除的文件数
     * @param bytes 释放的字节数
     */
    public record CleanStat(int files, long bytes) {
    }

    /**
     * 当前生效的正文转存阈值（字节）
     *
     * @return 阈值字节数
     */
    public int limitBytes() {
        Integer limit = configService.getInteger(ConfigKey.LOG_PAYLOAD_LIMIT_BYTES);
        if (limit != null && limit > 0) {
            return limit;
        }
        return defaultLimitBytes > 0 ? defaultLimitBytes : DEFAULT_LIMIT_BYTES;
    }

    /**
     * 按当前阈值判断正文是否需要转存
     *
     * @param text 正文
     * @return 需要转存返回 true
     */
    public boolean thresholdHit(String text) {
        return thresholdHit(text, limitBytes());
    }

    /**
     * 按指定阈值判断正文是否需要转存（按 UTF-8 字节数）
     *
     * @param text       正文
     * @param limitBytes 阈值字节数
     * @return 需要转存返回 true
     */
    public boolean thresholdHit(String text, int limitBytes) {
        if (text == null || text.isEmpty() || limitBytes <= 0) {
            return false;
        }
        int len = text.length();
        //字符数已超过阈值时，字节数必然超过
        if (len > limitBytes) {
            return true;
        }
        //UTF-8 每个 char 最多 3 字节，字符数换算后仍不超时无需再编码
        if ((long) len * 3 <= limitBytes) {
            return false;
        }
        return bytesOf(text) > limitBytes;
    }

    /**
     * 计算正文的 UTF-8 字节数
     *
     * @param text 正文
     * @return 字节数，null 视为 0
     */
    public static long bytesOf(String text) {
        return text == null ? 0L : text.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * 把正文 gzip 压缩后保存为正文文件（无尝试序号）
     *
     * @param type  日志类型
     * @param id    日志ID
     * @param time  日志时间，用于计算到期时间
     * @param field 字段
     * @param text  正文
     * @return 文件ID；并发受限或保存失败返回 null，由调用方降级为摘要
     */
    public Long write(LogType type, Long id, LocalDateTime time, Field field, String text) {
        return write(type, id, null, time, field, text);
    }

    /**
     * 把正文 gzip 压缩后保存为正文文件
     *
     * @param type  日志类型
     * @param id    日志ID
     * @param seq   尝试序号，同一日志多次请求时用于区分各次正文；为 null 时文件名不带序号
     * @param time  日志时间，用于计算到期时间
     * @param field 字段
     * @param text  正文
     * @return 文件ID；并发受限或保存失败返回 null，由调用方降级为摘要
     */
    public Long write(LogType type, Long id, Integer seq, LocalDateTime time, Field field, String text) {
        if (type == null || id == null || field == null || text == null) {
            return null;
        }
        LocalDateTime ts = time == null ? LocalDateTime.now() : time;
        if (!writePermits.tryAcquire()) {
            return null;
        }
        try {
            byte[] data = gzip(text);
            return fileService.save(data, fileName(type, id, seq, field), null, type.getSource(), expireAt(type, ts));
        } catch (Throwable e) {
            log.warn("==> 日志正文转存失败,type:{},id:{},字段:{},原因:{}", type.getDir(), id, field.getSuffix(), e.getMessage());
            return null;
        } finally {
            writePermits.release();
        }
    }

    /**
     * 按文件ID读取正文（gzip 解压）
     *
     * @param fileId 正文文件ID
     * @return 正文内容；文件不存在、已过期或解压后超过读取上限时返回 null
     */
    public String read(Long fileId) {
        if (fileId == null) {
            return null;
        }
        try {
            byte[] data = fileService.readBytes(fileId);
            if (data == null || data.length == 0) {
                return null;
            }
            try (var in = new GZIPInputStream(new ByteArrayInputStream(data));
                 var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                var sb = new StringBuilder();
                char[] buf = new char[8192];
                long chars = 0L;
                int n;
                while ((n = reader.read(buf)) > 0) {
                    chars += n;
                    if (chars > MAX_READ_CHARS) {
                        log.warn("==> 日志正文解压后超过在线读取上限,fileId:{}", fileId);
                        return null;
                    }
                    sb.append(buf, 0, n);
                }
                return sb.toString();
            }
        } catch (Throwable e) {
            log.warn("==> 读取日志正文文件失败,fileId:{},原因:{}", fileId, e.getMessage());
            return null;
        }
    }

    /**
     * 统计某类日志正文文件的占用（不分租户）
     *
     * @param type 日志类型
     * @return 占用统计
     */
    public StorageStat storage(LogType type) {
        if (type == null) {
            return new StorageStat(0L, 0L, null);
        }
        var files = masterDb.queryable(SysFileEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysFileEntity.class))))
                .where(file -> file.source().eq(type.getSource()))
                .toList();
        if (files.isEmpty()) {
            return new StorageStat(0L, 0L, null);
        }
        var pathIds = files.stream().map(SysFileEntity::getFilePathId).filter(id -> id != null).distinct().toList();
        Map<Long, Long> sizeByPathId = Map.of();
        if (!pathIds.isEmpty()) {
            var paths = masterDb.queryable(SysFilePathEntity.class)
                    .where(path -> path.id().in(pathIds))
                    .toList();
            sizeByPathId = paths.stream().filter(path -> path.getSize() != null)
                    .collect(Collectors.toMap(SysFilePathEntity::getId, SysFilePathEntity::getSize, (a, _) -> a));
        }
        return summarize(files, sizeByPathId);
    }

    /**
     * 汇总正文文件占用：同一物理路径被多条记录复用时只计一次
     *
     * @param files       正文文件记录
     * @param sizeByPathId 物理路径ID → 文件大小
     * @return 占用统计
     */
    static StorageStat summarize(List<SysFileEntity> files, Map<Long, Long> sizeByPathId) {
        long bytes = 0L;
        var counted = new HashSet<Long>();
        LocalDate oldest = null;
        for (var file : files) {
            var pathId = file.getFilePathId();
            if (pathId != null && counted.add(pathId)) {
                var size = sizeByPathId.get(pathId);
                if (size != null) {
                    bytes += size;
                }
            }
            var createTime = file.getCreateTime();
            if (createTime != null) {
                var day = createTime.toLocalDate();
                if (oldest == null || day.isBefore(oldest)) {
                    oldest = day;
                }
            }
        }
        return new StorageStat(bytes, files.size(), oldest);
    }

    /**
     * 清理某类日志已过期的正文文件（到期时间早于当前时间）
     *
     * @param type 日志类型
     * @return 清理结果
     */
    public CleanStat cleanExpired(LogType type) {
        if (type == null) {
            return new CleanStat(0, 0L);
        }
        var result = fileService.deleteFilesBySource(type.getSource(), LocalDateTime.now());
        return new CleanStat(result.files(), result.bytes());
    }

    /**
     * 删除某类日志的全部正文文件（手动清空日志时联动）
     *
     * @param type 日志类型
     * @return 清理结果
     */
    public CleanStat clear(LogType type) {
        if (type == null) {
            return new CleanStat(0, 0L);
        }
        var result = fileService.deleteFilesBySource(type.getSource(), null);
        return new CleanStat(result.files(), result.bytes());
    }

    /**
     * 物理删除某类日志中已逻辑删除超过指定天数的正文文件记录
     *
     * @param type 日志类型
     * @param days 逻辑删除后的保留天数
     * @return 删除的记录数
     */
    public int purgeDeleted(LogType type, int days) {
        if (type == null) {
            return 0;
        }
        return fileService.deleteDeletedFilesBySource(type.getSource(), days);
    }

    /**
     * 大正文的库内提示文案
     *
     * @param label  正文名称
     * @param size   正文字节数
     * @param stored 是否已成功转存为独立文件
     * @return 提示文案
     */
    public static String tip(String label, long size, boolean stored) {
        if (stored) {
            return label + "过大（" + formatSize(size) + "），已转存为独立文件，请在日志详情中查看完整内容";
        }
        return label + "过大（" + formatSize(size) + "），转存失败，本次未保留完整内容";
    }

    /**
     * 格式化字节数，用于提示文案
     *
     * @param bytes 字节数
     * @return 形如 512B、64.0KB、2.3MB 的文本
     */
    public static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + "B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format("%.1fKB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format("%.1fMB", mb);
        }
        return String.format("%.2fGB", mb / 1024.0);
    }

    /**
     * 正文文件的到期时间：日志时间加上该类日志的保留天数，再加类型专属缓冲天数
     *
     * @param type 日志类型
     * @param time 日志时间
     * @return 到期时间，保留天数为空或非正数时返回 null（永久保留）
     */
    private LocalDateTime expireAt(LogType type, LocalDateTime time) {
        Integer days = configService.getInteger(type.getKeepDaysKey());
        return days != null && days > 0 ? time.plusDays(days + type.getBufferDays()) : null;
    }

    /**
     * 正文文件名：按类型、日志ID、尝试序号与字段拼接，便于在文件服务中定位
     *
     * @param type  日志类型
     * @param id    日志ID
     * @param seq   尝试序号，为 null 时文件名不带序号
     * @param field 字段
     * @return 文件名
     */
    private static String fileName(LogType type, Long id, Integer seq, Field field) {
        var name = new StringBuilder("log-payload-").append(type.getDir()).append('-').append(id);
        if (seq != null) {
            name.append('-').append(seq);
        }
        return name.append('-').append(field.getSuffix()).append(".txt.gz").toString();
    }

    /**
     * gzip 压缩正文
     *
     * @param text 正文
     * @return 压缩后的字节
     * @throws java.io.IOException 压缩失败
     */
    private static byte[] gzip(String text) throws java.io.IOException {
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }
}
