package com.openloom.core.service.impl.log.export;

import com.openloom.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * 日志事件流式读取器：支持明文与 .log.gz，按行头归组事件，活动文件按打开时快照长度限制读取上界。
 */
@Slf4j
public final class LogEventReader {
    /**
     * 单行最大缓存字节数，超出部分丢弃，避免超长行导致内存膨胀
     */
    private static final int MAX_LINE_BYTES = 8 * 1024 * 1024;

    private LogEventReader() {
    }

    /**
     * 打开本地日志文件的事件迭代器
     *
     * @param ref    日志文件引用
     * @param tmpDir 溢出临时目录
     * @return 事件迭代器
     * @throws IOException 打开失败
     */
    public static Iterator<LogEvent> open(LogFileLocator.LogFileRef ref, Path tmpDir) throws IOException {
        long limit = -1;
        if (ref.active()) {
            limit = Files.exists(ref.path()) ? Files.size(ref.path()) : 0;
        }
        InputStream raw = new FileInputStream(ref.path().toFile());
        if (limit >= 0) {
            raw = new BoundedInputStream(raw, limit);
        }
        InputStream in;
        if (ref.fileName().endsWith(".gz")) {
            in = gzip(raw, ref.fileName());
        } else {
            in = new BufferedInputStream(raw);
        }
        return new EventIterator(in, ref.fileName(), tmpDir, true);
    }

    /**
     * 打开远程明文事件流的事件迭代器
     *
     * @param in      输入流
     * @param name    节点/流名称（错误提示用）
     * @param tmpDir  溢出临时目录
     * @param closeOnClose 迭代结束或异常时是否关闭输入流
     * @return 事件迭代器
     */
    public static Iterator<LogEvent> openStream(InputStream in, String name, Path tmpDir, boolean closeOnClose) {
        return new EventIterator(new BufferedInputStream(in), name, tmpDir, closeOnClose);
    }

    private static InputStream gzip(InputStream raw, String name) throws IOException {
        try {
            return new GZIPInputStream(raw);
        } catch (ZipException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
            }
            throw new BusinessException("日志文件 gzip 头非法：" + name);
        } catch (IOException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
            }
            throw new BusinessException("读取日志文件失败：" + name + "（" + e.getMessage() + "）");
        }
    }

    /**
     * 顺序事件迭代器
     */
    private static final class EventIterator implements Iterator<LogEvent> {
        private final InputStream in;
        private final String name;
        private final Path tmpDir;
        private final boolean closeOnClose;
        private LogEvent current;
        private LogEvent next;
        private boolean eof;
        private boolean sawBytes;
        private boolean sawHeader;
        private boolean warnedNoHeader;
        private boolean closed;

        EventIterator(InputStream in, String name, Path tmpDir, boolean closeOnClose) {
            this.in = in;
            this.name = name;
            this.tmpDir = tmpDir;
            this.closeOnClose = closeOnClose;
        }

        @Override
        public boolean hasNext() {
            advance();
            return next != null;
        }

        @Override
        public LogEvent next() {
            advance();
            if (next == null) {
                throw new NoSuchElementException();
            }
            var result = next;
            next = null;
            return result;
        }

        private void advance() {
            if (next != null || eof) {
                return;
            }
            try {
                while (true) {
                    var line = readLine(in);
                    if (line == null) {
                        if (current != null) {
                            next = current;
                            current = null;
                            return;
                        }
                        closeInput();
                        if (sawBytes && !sawHeader) {
                            throw new BusinessException("日志文件未识别到标准日志行头，请检查 logback pattern：" + name);
                        }
                        eof = true;
                        return;
                    }
                    if (line.length > 0) {
                        sawBytes = true;
                    }
                    var time = LogEventParser.parseHeaderTime(line);
                    if (time != null) {
                        sawHeader = true;
                        if (current != null) {
                            var finished = current;
                            current = new LogEvent(time, tmpDir);
                            current.addLine(line);
                            next = finished;
                            return;
                        }
                        current = new LogEvent(time, tmpDir);
                        current.addLine(line);
                    } else if (current != null) {
                        current.addLine(line);
                    } else if (sawBytes && !warnedNoHeader) {
                        warnedNoHeader = true;
                        log.warn("日志流首个行头前存在无法识别的内容，已丢弃：{}", name);
                    }
                }
            } catch (BusinessException e) {
                cleanupCurrent();
                throw e;
            } catch (EOFException e) {
                //截断的 gzip 流：保留已完整读取的事件
                log.warn("日志文件流被截断，已保留完整事件：{}", name);
                closeInput();
                if (current != null) {
                    next = current;
                    current = null;
                } else {
                    eof = true;
                }
            } catch (ZipException e) {
                cleanupCurrent();
                throw new BusinessException("日志文件 gzip 流非法：" + name + "（" + e.getMessage() + "）");
            } catch (IOException e) {
                cleanupCurrent();
                throw new BusinessException("读取日志文件失败：" + name + "（" + e.getMessage() + "）");
            }
        }

        private void cleanupCurrent() {
            if (current != null) {
                current.close();
                current = null;
            }
            closeInput();
        }

        private void closeInput() {
            if (closeOnClose && !closed) {
                closed = true;
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }

        private static byte[] readLine(InputStream in) throws IOException {
            var buffer = new ByteArrayOutputStream(256);
            boolean any = false;
            while (true) {
                int b = in.read();
                if (b < 0) {
                    return any ? buffer.toByteArray() : null;
                }
                any = true;
                if (b == '\n') {
                    return buffer.toByteArray();
                }
                if (buffer.size() < MAX_LINE_BYTES) {
                    buffer.write(b);
                }
            }
        }
    }

    /**
     * 限制读取上界的输入流（活动文件快照长度）
     */
    private static final class BoundedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        BoundedInputStream(InputStream delegate, long limit) {
            this.delegate = delegate;
            this.remaining = Math.max(0, limit);
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = delegate.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) {
                remaining -= n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
