package com.openloom.core.service.impl.log.export;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;

/**
 * 日志事件归并器：有界乱序窗口重排、节点内多文件归并、跨节点 k 路归并（时间相同按 nodeId 字典序）。
 */
public final class LogEventMerger {
    /**
     * 乱序窗口（毫秒）
     */
    public static final long REORDER_WINDOW_MS = 300;
    /**
     * 乱序缓冲最大事件数
     */
    public static final int MAX_BUFFERED_EVENTS = 2000;

    private LogEventMerger() {
    }

    /**
     * 节点输入
     *
     * @param nodeId   节点ID
     * @param iterator 该节点已按时间排序的事件迭代器
     */
    public record NodeInput(String nodeId, Iterator<LogEvent> iterator) {
    }

    /**
     * 带节点标识的事件
     *
     * @param nodeId 节点ID
     * @param event  事件
     */
    public record NodeEvent(String nodeId, LogEvent event) {
    }

    /**
     * 有界乱序窗口重排：按时间输出，最多缓冲 maxBuffered 个事件或窗口外事件。
     *
     * @param input       输入迭代器
     * @param windowMillis 乱序窗口
     * @param maxBuffered 最大缓冲事件数
     * @return 重排后的迭代器
     */
    public static Iterator<LogEvent> reorder(Iterator<LogEvent> input, long windowMillis, int maxBuffered) {
        return new ReorderIterator(input, windowMillis, maxBuffered);
    }

    /**
     * 节点内多文件归并：按事件时间做最小堆归并（同一文件内顺序保持稳定）
     *
     * @param inputs 文件事件迭代器列表
     * @return 归并后的迭代器
     */
    public static Iterator<LogEvent> mergeSequential(List<Iterator<LogEvent>> inputs) {
        return new FilesMergeIterator(inputs);
    }

    private static final class FileEntry {
        final Iterator<LogEvent> iterator;
        final int order;
        LogEvent event;

        FileEntry(Iterator<LogEvent> iterator, int order) {
            this.iterator = iterator;
            this.order = order;
        }
    }

    private static final class FilesMergeIterator implements Iterator<LogEvent> {
        private final PriorityQueue<FileEntry> heap = new PriorityQueue<>(Comparator
                .comparingLong((FileEntry e) -> e.event.timeMillis())
                .thenComparingInt(e -> e.order));
        private LogEvent next;

        FilesMergeIterator(List<Iterator<LogEvent>> inputs) {
            int order = 0;
            for (var iterator : inputs) {
                var entry = new FileEntry(iterator, order++);
                if (iterator.hasNext()) {
                    entry.event = iterator.next();
                    heap.add(entry);
                }
            }
        }

        private void advance() {
            if (next != null) {
                return;
            }
            var top = heap.poll();
            if (top == null) {
                return;
            }
            next = top.event;
            if (top.iterator.hasNext()) {
                top.event = top.iterator.next();
                heap.add(top);
            } else {
                top.event = null;
            }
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
    }

    /**
     * 时间范围过滤 [fromMillis, toMillis)，范围外事件关闭释放
     *
     * @param input      输入迭代器
     * @param fromMillis 起始（含）
     * @param toMillis   结束（不含）
     * @return 过滤后的迭代器
     */
    public static Iterator<LogEvent> filterRange(Iterator<LogEvent> input, long fromMillis, long toMillis) {
        return new Iterator<>() {
            private LogEvent next;
            private boolean eof;

            private void advance() {
                if (next != null || eof) {
                    return;
                }
                while (input.hasNext()) {
                    var event = input.next();
                    long t = event.timeMillis();
                    if (t < fromMillis || t >= toMillis) {
                        event.close();
                        continue;
                    }
                    next = event;
                    return;
                }
                eof = true;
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
        };
    }

    /**
     * 跨节点 k 路归并：时间相同按 nodeId 字典序稳定排序，只输出 [fromMillis, toMillis)。
     *
     * @param inputs     节点输入列表
     * @param fromMillis 起始（含）
     * @param toMillis   结束（不含）
     * @return 归并后的带节点事件迭代器
     */
    public static Iterator<NodeEvent> mergeNodes(List<NodeInput> inputs, long fromMillis, long toMillis) {
        return new MergeNodesIterator(inputs, fromMillis, toMillis);
    }

    private static final class Entry {
        final String nodeId;
        final Iterator<LogEvent> iterator;
        final int order;
        LogEvent event;

        Entry(String nodeId, Iterator<LogEvent> iterator, int order) {
            this.nodeId = nodeId;
            this.iterator = iterator;
            this.order = order;
        }
    }

    private static final class MergeNodesIterator implements Iterator<NodeEvent> {
        private final PriorityQueue<Entry> heap;
        private final long toMillis;
        private final List<Entry> entries = new ArrayList<>();
        private NodeEvent next;
        private boolean eof;

        MergeNodesIterator(List<NodeInput> inputs, long fromMillis, long toMillis) {
            this.toMillis = toMillis;
            this.heap = new PriorityQueue<>(Comparator
                    .comparingLong((Entry e) -> e.event.timeMillis())
                    .thenComparing(e -> e.nodeId)
                    .thenComparingInt(e -> e.order));
            int order = 0;
            for (var input : inputs) {
                var entry = new Entry(input.nodeId(), input.iterator(), order++);
                entries.add(entry);
                pushNext(entry, fromMillis);
            }
        }

        private void pushNext(Entry entry, long fromMillis) {
            while (entry.iterator.hasNext()) {
                var event = entry.iterator.next();
                if (event.timeMillis() < fromMillis) {
                    event.close();
                    continue;
                }
                if (event.timeMillis() >= toMillis) {
                    event.close();
                    return;
                }
                entry.event = event;
                heap.add(entry);
                return;
            }
        }

        private void advance() {
            if (next != null || eof) {
                return;
            }
            var top = heap.poll();
            if (top == null) {
                eof = true;
                return;
            }
            var event = top.event;
            top.event = null;
            next = new NodeEvent(top.nodeId, event);
            pushNext(top, Long.MIN_VALUE);
        }

        @Override
        public boolean hasNext() {
            advance();
            return next != null;
        }

        @Override
        public NodeEvent next() {
            advance();
            if (next == null) {
                throw new NoSuchElementException();
            }
            var result = next;
            next = null;
            return result;
        }
    }

    private static final class ReorderIterator implements Iterator<LogEvent> {
        private final Iterator<LogEvent> input;
        private final long windowMillis;
        private final int maxBuffered;
        private final PriorityQueue<LogEvent> buffer = new PriorityQueue<>(
                Comparator.comparingLong(LogEvent::timeMillis));
        private LogEvent peeked;
        private boolean inputEof;
        private boolean peekedValid;
        private LogEvent next;

        ReorderIterator(Iterator<LogEvent> input, long windowMillis, int maxBuffered) {
            this.input = input;
            this.windowMillis = windowMillis;
            this.maxBuffered = Math.max(1, maxBuffered);
        }

        private boolean peekInput() {
            if (peekedValid) {
                return true;
            }
            if (peeked != null) {
                peekedValid = true;
                return true;
            }
            if (inputEof) {
                return false;
            }
            if (input.hasNext()) {
                peeked = input.next();
                peekedValid = true;
                return true;
            }
            inputEof = true;
            return false;
        }

        private LogEvent takeInput() {
            var value = peeked;
            peeked = null;
            peekedValid = false;
            return value;
        }

        private void advance() {
            if (next != null) {
                return;
            }
            while (true) {
                if (buffer.isEmpty()) {
                    if (!peekInput()) {
                        return;
                    }
                    buffer.add(takeInput());
                    continue;
                }
                var oldest = buffer.peek();
                boolean canTake = peekInput()
                        && buffer.size() < maxBuffered
                        && peeked.timeMillis() - oldest.timeMillis() <= windowMillis;
                if (canTake) {
                    buffer.add(takeInput());
                    continue;
                }
                next = buffer.poll();
                return;
            }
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
    }
}
