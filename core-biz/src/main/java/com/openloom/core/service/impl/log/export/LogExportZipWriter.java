package com.openloom.core.service.impl.log.export;

import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 进程日志导出压缩包写入器：单机原始文件打包、集群合并流单条目打包。
 */
public final class LogExportZipWriter {
    private LogExportZipWriter() {
    }

    /**
     * 流式输出回调
     */
    @FunctionalInterface
    public interface StreamWriter {
        void write(OutputStream out) throws IOException;
    }

    /**
     * 单机模式：原始日志文件按给定顺序入 zip，.log.gz 用 STORED（预读 CRC/大小），.log 用 DEFLATED。
     *
     * @param zipFile 输出 zip 路径
     * @param files   原始日志文件列表
     * @throws IOException 写入失败
     */
    public static void writeSingle(Path zipFile, List<LogFileLocator.LogFileRef> files) throws IOException {
        try (var zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zipFile.toFile())))) {
            for (var ref : files) {
                var entry = new ZipEntry(ref.fileName());
                if (ref.fileName().endsWith(".gz")) {
                    entry.setMethod(ZipEntry.STORED);
                    long size = ref.path().toFile().length();
                    var crc = crc32(ref.path());
                    entry.setSize(size);
                    entry.setCompressedSize(size);
                    entry.setCrc(crc);
                    zos.putNextEntry(entry);
                    try (InputStream in = new FileInputStream(ref.path().toFile())) {
                        in.transferTo(zos);
                    }
                } else {
                    entry.setMethod(ZipEntry.DEFLATED);
                    zos.putNextEntry(entry);
                    try (InputStream in = new FileInputStream(ref.path().toFile())) {
                        in.transferTo(zos);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    /**
     * 集群模式：单个合并日志条目（DEFLATED），由回调流式写入明文内容
     *
     * @param zipFile   输出 zip 路径
     * @param entryName 条目名
     * @param writer    内容写入回调
     * @throws IOException 写入失败
     */
    public static void writeCluster(Path zipFile, String entryName, StreamWriter writer) throws IOException {
        try (var zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zipFile.toFile())))) {
            var entry = new ZipEntry(entryName);
            entry.setMethod(ZipEntry.DEFLATED);
            zos.putNextEntry(entry);
            writer.write(zos);
            zos.closeEntry();
        }
    }

    private static long crc32(Path file) throws IOException {
        var crc = new CRC32();
        byte[] buf = new byte[8192];
        try (InputStream in = new FileInputStream(file.toFile())) {
            int n;
            while ((n = in.read(buf)) > 0) {
                crc.update(buf, 0, n);
            }
        }
        return crc.getValue();
    }
}
