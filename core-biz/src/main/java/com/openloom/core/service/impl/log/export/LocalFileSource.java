package com.openloom.core.service.impl.log.export;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 本节点日志数据源：直接读取本地候选日志文件并归并为时间有序事件流。
 */
public final class LocalFileSource implements LogExportSource {
    private final String nodeId;
    private final LogFileLocator locator;
    private final LocalDate from;
    private final LocalDate to;
    private final long fromMillis;
    private final long toMillis;
    private final Path tmpDir;
    private final long totalBytes;
    private Iterator<LogEvent> iterator = Collections.emptyIterator();

    public LocalFileSource(String nodeId, LogFileLocator locator, LocalDate from, LocalDate to,
                           long fromMillis, long toMillis, Path tmpDir) {
        this.nodeId = nodeId;
        this.locator = locator;
        this.from = from;
        this.to = to;
        this.fromMillis = fromMillis;
        this.toMillis = toMillis;
        this.tmpDir = tmpDir;
        long sum = 0;
        for (var ref : locator.listForRange(from, to)) {
            sum += LogFileLocator.uncompressedSize(ref);
        }
        this.totalBytes = sum;
    }

    @Override
    public String nodeId() {
        return nodeId;
    }

    @Override
    public void open() {
        var files = locator.listForRange(from, to);
        if (files.isEmpty()) {
            iterator = Collections.emptyIterator();
            return;
        }
        var inputs = new ArrayList<Iterator<LogEvent>>(files.size());
        for (var ref : files) {
            try {
                inputs.add(LogEventReader.open(ref, tmpDir));
            } catch (IOException e) {
                throw new com.openloom.common.exception.BusinessException(
                        "读取节点[" + nodeId + "]日志文件失败：" + ref.fileName() + "（" + e.getMessage() + "）");
            }
        }
        var merged = LogEventMerger.mergeSequential(inputs);
        var filtered = LogEventMerger.filterRange(merged, fromMillis, toMillis);
        iterator = LogEventMerger.reorder(filtered, LogEventMerger.REORDER_WINDOW_MS, LogEventMerger.MAX_BUFFERED_EVENTS);
    }

    @Override
    public long totalBytes() {
        return totalBytes;
    }

    @Override
    public Iterator<LogEvent> events() {
        return iterator;
    }

    /**
     * 单机模式直接列出全部原始文件
     *
     * @return 全部日志文件
     */
    public List<LogFileLocator.LogFileRef> allFiles() {
        return locator.listAll();
    }
}
