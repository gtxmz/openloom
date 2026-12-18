package com.openloom.core.service.impl.log.export;

import java.io.BufferedInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 单个日志事件（行头 + 续行）的流式缓冲：内存超过阈值溢出到临时 .evt 文件，带硬上限截断保护。
 */
public final class LogEvent implements AutoCloseable {
    /**
     * 单事件内存溢写阈值（字节）
     */
    public static final long SPILL_BYTES = 2L * 1024 * 1024;
    /**
     * 单事件内存溢写阈值（行数）
     */
    public static final int SPILL_LINES = 5000;
    /**
     * 单事件硬上限（字节），超过后截断并写截断标记
     */
    public static final long HARD_MAX_BYTES = 64L * 1024 * 1024;

    private final long timeMillis;
    private final Path tmpDir;
    private final List<byte[]> lines = new ArrayList<>();
    private Path spillFile;
    private OutputStream spillOut;
    private long lineCount;
    private long byteSize;
    private boolean truncated;

    public LogEvent(long timeMillis, Path tmpDir) {
        this.timeMillis = timeMillis;
        this.tmpDir = tmpDir;
    }

    public long timeMillis() {
        return timeMillis;
    }

    public long lineCount() {
        return lineCount;
    }

    public long byteSize() {
        return byteSize;
    }

    public boolean truncated() {
        return truncated;
    }

    public Path spillFile() {
        return spillFile;
    }

    /**
     * 追加一行原始字节（不含换行）；超过硬上限时截断并丢弃后续行
     *
     * @param line 行字节
     * @throws IOException 写溢写文件失败
     */
    public void addLine(byte[] line) throws IOException {
        if (truncated) {
            return;
        }
        if (byteSize + line.length > HARD_MAX_BYTES) {
            truncated = true;
            return;
        }
        if (spillOut == null && (byteSize + line.length > SPILL_BYTES || lineCount >= SPILL_LINES)) {
            spillExisting();
        }
        if (spillOut != null) {
            spillOut.write(line);
            spillOut.write('\n');
        } else {
            lines.add(line);
        }
        lineCount++;
        byteSize += line.length;
    }

    private void spillExisting() throws IOException {
        var dir = tmpDir == null ? Path.of(System.getProperty("java.io.tmpdir")) : tmpDir;
        Files.createDirectories(dir);
        spillFile = Files.createTempFile(dir, "openloom-log-event-", ".evt");
        spillOut = new FileOutputStream(spillFile.toFile());
        for (var line : lines) {
            spillOut.write(line);
            spillOut.write('\n');
        }
        lines.clear();
    }

    private void finishSpill() throws IOException {
        if (spillOut != null) {
            spillOut.close();
            spillOut = null;
        }
    }

    /**
     * 输出事件：每行（含续行）前置前缀字符串
     *
     * @param out        输出流
     * @param linePrefix 行前缀（为空则不加）
     * @throws IOException 输出失败
     */
    public void writeTo(OutputStream out, String linePrefix) throws IOException {
        byte[] prefix = linePrefix == null || linePrefix.isEmpty()
                ? new byte[0] : linePrefix.getBytes(StandardCharsets.UTF_8);
        if (spillOut != null) {
            finishSpill();
        }
        if (spillFile != null) {
            writeSpilled(out, prefix);
        } else {
            for (var line : lines) {
                if (prefix.length > 0) {
                    out.write(prefix);
                }
                out.write(line);
                out.write('\n');
            }
        }
        if (truncated) {
            if (prefix.length > 0) {
                out.write(prefix);
            }
            out.write("[导出截断] 单事件超过 64MB 上限，后续内容已省略\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeSpilled(OutputStream out, byte[] prefix) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(spillFile))) {
            byte[] buf = new byte[8192];
            boolean atLineStart = true;
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (atLineStart) {
                        if (prefix.length > 0) {
                            out.write(prefix);
                        }
                        atLineStart = false;
                    }
                    out.write(buf[i]);
                    if (buf[i] == '\n') {
                        atLineStart = true;
                    }
                }
            }
        }
    }

    @Override
    public void close() {
        if (spillOut != null) {
            try {
                spillOut.close();
            } catch (IOException ignored) {
            }
            spillOut = null;
        }
        if (spillFile != null) {
            try {
                Files.deleteIfExists(spillFile);
            } catch (IOException ignored) {
            }
            spillFile = null;
        }
        lines.clear();
    }
}
