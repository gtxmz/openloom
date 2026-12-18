package com.openloom.core.service.impl.log.export;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;

/**
 * 远端节点日志数据源：通过内部流接口拉取并按时间有序解析事件。
 */
public final class RemoteNodeSource implements LogExportSource {
    private final String nodeId;
    private final String baseUrl;
    private final String token;
    private final String dateFrom;
    private final String dateTo;
    private final long fromMillis;
    private final long toMillis;
    private final Path tmpDir;
    private final LogExportRemoteClient client;
    private LogExportRemoteClient.RemoteStream stream;
    private long totalBytes;
    private Iterator<LogEvent> iterator = Collections.emptyIterator();

    public RemoteNodeSource(String nodeId, String baseUrl, String token, String dateFrom, String dateTo,
                            long fromMillis, long toMillis, Path tmpDir, LogExportRemoteClient client) {
        this.nodeId = nodeId;
        this.baseUrl = baseUrl;
        this.token = token;
        this.dateFrom = dateFrom;
        this.dateTo = dateTo;
        this.fromMillis = fromMillis;
        this.toMillis = toMillis;
        this.tmpDir = tmpDir;
        this.client = client;
    }

    @Override
    public String nodeId() {
        return nodeId;
    }

    @Override
    public void open() {
        stream = client.openStream(nodeId, baseUrl, token, dateFrom, dateTo);
        totalBytes = stream.totalBytes();
        if (totalBytes <= 0) {
            iterator = Collections.emptyIterator();
            return;
        }
        //远端流异常统一补充节点标识，便于整体失败点名
        var input = stream.body();
        var raw = LogEventReader.openStream(input, "节点[" + nodeId + "]", tmpDir, true);
        var filtered = LogEventMerger.filterRange(raw, fromMillis, toMillis);
        iterator = new NodeWrappedIterator(
                LogEventMerger.reorder(filtered, LogEventMerger.REORDER_WINDOW_MS, LogEventMerger.MAX_BUFFERED_EVENTS), nodeId);
    }

    @Override
    public long totalBytes() {
        return totalBytes;
    }

    @Override
    public Iterator<LogEvent> events() {
        return iterator;
    }

    @Override
    public void close() {
        if (stream != null) {
            stream.cancel();
            stream = null;
        }
    }

    /**
     * 读取异常时补充节点标识
     */
    private static final class NodeWrappedIterator implements Iterator<LogEvent> {
        private final Iterator<LogEvent> delegate;
        private final String nodeId;

        NodeWrappedIterator(Iterator<LogEvent> delegate, String nodeId) {
            this.delegate = delegate;
            this.nodeId = nodeId;
        }

        @Override
        public boolean hasNext() {
            try {
                return delegate.hasNext();
            } catch (RuntimeException e) {
                throw new com.openloom.common.exception.BusinessException(
                        "节点[" + nodeId + "]日志流解析失败：" + e.getMessage());
            }
        }

        @Override
        public LogEvent next() {
            try {
                return delegate.next();
            } catch (RuntimeException e) {
                throw new com.openloom.common.exception.BusinessException(
                        "节点[" + nodeId + "]日志流解析失败：" + e.getMessage());
            }
        }
    }
}
