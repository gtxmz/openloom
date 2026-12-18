package com.openloom.core.service.impl.log.export;

import com.openloom.common.exception.BusinessException;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 进程日志文件定位器：从运行中的 logback 上下文解析活动文件与滚动文件命名规则，按日期窗口列出候选文件。
 */
@Component
public class LogFileLocator {
    /**
     * 日志时间统一时区
     */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 候选文件引用
     *
     * @param path     文件路径
     * @param fileName 文件名（zip 条目名沿用）
     * @param active   是否活动文件
     * @param date     滚动日期（活动文件为 null）
     * @param index    滚动分片序号（活动文件为 0）
     */
    public record LogFileRef(Path path, String fileName, boolean active, LocalDate date, int index) {
    }

    /**
     * 日志位置（活动文件路径 + 滚动扩展名/正则）
     *
     * @param activeFile 活动文件路径
     * @param extension  滚动文件扩展名（.log / .log.gz）
     * @param rollingRegex 滚动文件名匹配正则
     */
    public record LogLocation(Path activeFile, String extension, String rollingRegex) {
    }

    private final LogLocation location;

    public LogFileLocator() {
        this(detect());
    }

    public LogFileLocator(LogLocation location) {
        this.location = location;
    }

    public LogLocation location() {
        return location;
    }

    /**
     * 从 logback 运行态解析实际活动文件与滚动规则
     *
     * @return 日志位置
     */
    public static LogLocation detect() {
        Path active = null;
        String pattern = null;
        try {
            var factory = LoggerFactory.getILoggerFactory();
            if (factory != null) {
                var getLogger = factory.getClass().getMethod("getLogger", String.class);
                var root = getLogger.invoke(factory, org.slf4j.Logger.ROOT_LOGGER_NAME);
                var appender = getAppender(root, "Async-File");
                if (appender == null) {
                    appender = getAppender(root, "File");
                }
                if (appender != null) {
                    var inner = innerAppender(appender);
                    if (inner != null) {
                        active = invokePath(inner, "getFile");
                        pattern = invokeString(invokeObject(inner, "getRollingPolicy"), "getFileNamePattern");
                    }
                }
            }
        } catch (Throwable ignored) {
            //运行态解析失败时回退配置读取
        }
        String base;
        String extension;
        var cfg = Solon.cfg();
        if (active == null) {
            base = cfg == null ? "logs/openloom" : cfg.get("solon.logging.appender.file.name", "logs/${solon.app.name}");
            if (base.contains("${solon.app.name}")) {
                var appName = cfg == null ? "openloom" : cfg.get("solon.app.name", "openloom");
                base = base.replace("${solon.app.name}", appName);
            }
            if (!base.endsWith(".log")) {
                active = Paths.get(base + ".log");
            } else {
                active = Paths.get(base);
                base = base.substring(0, base.length() - 4);
            }
        }
        extension = cfg == null ? ".log.gz" : cfg.get("solon.logging.appender.file.extension", ".log");
        if (active.isAbsolute() == false) {
            active = active.toAbsolutePath().normalize();
        }
        if (pattern == null || pattern.isBlank()) {
            pattern = "${FILE_LOG_NAME}_%d{yyyy-MM-dd}_%i${FILE_LOG_EXTENSION}";
        }
        var fileName = active.getFileName().toString();
        var baseName = fileName.endsWith(".log") ? fileName.substring(0, fileName.length() - 4) : fileName;
        if (!isSupportedExtension(extension)) {
            throw new BusinessException("不支持的日志滚动压缩格式：" + extension + "（仅支持 .log 与 .log.gz）");
        }
        var regex = "^" + Pattern.quote(baseName) + "_(\\d{4}-\\d{2}-\\d{2})_(\\d+)" + Pattern.quote(extension) + "$";
        return new LogLocation(active, extension, regex);
    }

    private static Object getAppender(Object logger, String name) throws Exception {
        var method = logger.getClass().getMethod("getAppender", String.class);
        return method.invoke(logger, name);
    }

    private static Object innerAppender(Object appender) throws Exception {
        var it = invokeObject(appender, "iteratorForAppenders");
        if (it instanceof java.util.Iterator<?> iterator && iterator.hasNext()) {
            return iterator.next();
        }
        return null;
    }

    private static Object invokeObject(Object target, String method) {
        if (target == null) {
            return null;
        }
        try {
            Method m = target.getClass().getMethod(method);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Exception e) {
            return null;
        }
    }

    private static String invokeString(Object target, String method) {
        var value = invokeObject(target, method);
        return value == null ? null : String.valueOf(value);
    }

    private static Path invokePath(Object target, String method) {
        var value = invokeString(target, method);
        return value == null || value.isBlank() ? null : Paths.get(value);
    }

    private static boolean isSupportedExtension(String extension) {
        return ".log".equals(extension) || ".log.gz".equals(extension);
    }

    /**
     * 列出全部日志文件（单机打包用）：滚动文件按日期与分片升序，活动文件最后
     *
     * @return 全部原始日志文件
     */
    public List<LogFileRef> listAll() {
        var dir = location.activeFile().getParent();
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        var regex = Pattern.compile(location.rollingRegex());
        var activeName = location.activeFile().getFileName().toString();
        var rolled = new ArrayList<LogFileRef>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                var name = path.getFileName().toString();
                if (name.equals(activeName)) {
                    return;
                }
                var matcher = regex.matcher(name);
                if (matcher.matches()) {
                    try {
                        var date = LocalDate.parse(matcher.group(1));
                        var index = Integer.parseInt(matcher.group(2));
                        rolled.add(new LogFileRef(path, name, false, date, index));
                    } catch (RuntimeException ignored) {
                        //非标准文件名忽略
                    }
                }
            });
        } catch (IOException e) {
            throw new BusinessException("扫描日志目录失败：" + e.getMessage());
        }
        rolled.sort(Comparator.comparing(LogFileRef::date).thenComparingInt(LogFileRef::index));
        if (Files.isRegularFile(location.activeFile())) {
            rolled.add(new LogFileRef(location.activeFile(), activeName, true, null, 0));
        }
        return rolled;
    }

    /**
     * 按日期范围精确筛选原始日志文件（单机打包用）：滚动文件按文件名日期归属，活动文件仅在范围包含今天时纳入
     *
     * @param from 起始日期
     * @param to   结束日期
     * @return 候选文件（滚动文件升序，活动文件最后）
     */
    public List<LogFileRef> listForExactRange(LocalDate from, LocalDate to) {
        var today = LocalDate.now(ZONE);
        var result = new ArrayList<LogFileRef>();
        for (var ref : listAll()) {
            if (ref.active()) {
                if (!today.isBefore(from) && !today.isAfter(to)) {
                    result.add(ref);
                }
            } else if (!ref.date().isBefore(from) && !ref.date().isAfter(to)) {
                result.add(ref);
            }
        }
        return result;
    }

    /**
     * 按日期范围列出候选日志文件（窗口前后各放宽 1 天吸收滚动时区/跨零点偏差）
     *
     * @param from 起始日期
     * @param to   结束日期
     * @return 候选文件（滚动文件升序，活动文件最后）
     */
    public List<LogFileRef> listForRange(LocalDate from, LocalDate to) {
        var windowStart = from.minusDays(1);
        var windowEnd = to.plusDays(1);
        var result = new ArrayList<LogFileRef>();
        for (var ref : listAll()) {
            if (ref.active()) {
                var today = LocalDate.now(ZONE);
                if (!today.isBefore(windowStart) && !today.isAfter(windowEnd)) {
                    result.add(ref);
                }
            } else if (!ref.date().isBefore(windowStart) && !ref.date().isAfter(windowEnd)) {
                result.add(ref);
            }
        }
        return result;
    }

    /**
     * 文件解压后大小估计：明文取文件长度，.gz 取尾 4 字节 ISIZE
     *
     * @param ref 文件引用
     * @return 解压后字节数估计
     */
    public static long uncompressedSize(LogFileRef ref) {
        try {
            var size = Files.size(ref.path());
            if (!ref.fileName().endsWith(".gz") || size < 18) {
                return size;
            }
            try (var raf = new RandomAccessFile(ref.path().toFile(), "r")) {
                raf.seek(size - 4);
                int b0 = raf.read();
                int b1 = raf.read();
                int b2 = raf.read();
                int b3 = raf.read();
                long isize = ((long) b3 << 24) | ((long) b2 << 16) | ((long) b1 << 8) | b0;
                return isize < 0 ? size : isize;
            }
        } catch (IOException e) {
            return 0;
        }
    }
}
