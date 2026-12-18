package com.openloom.core.service.impl.log;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.log.SysAccessLogEntity;
import com.openloom.core.domain.log.SysOpLogEntity;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Inject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * 访问/操作日志批量写库：采集线程只入队，单个虚拟线程按批取出合并插入，
 * 把每请求一次 INSERT 的网络往返摊薄为整批一次。
 * <p>
 * 丢弃策略按日志类型区分：访问日志量大且可再生，队列满时丢弃并计数告警；
 * 操作日志属于审计证据，队列满时改由调用线程同步写库，仍失败则拆单条重试，最后降级写本地补录文件，
 * 由启动时与空闲时自动回放，不做静默丢弃。
 */
@Component
@XSlf4j
public class LogBatchWriter {

    /** 队列上限：约等于高峰期数秒的日志量 */
    private static final int MAX_QUEUE = 20000;
    /** 单批最多合并行数（关闭时的分批 flush 也按该粒度） */
    private static final int MAX_BATCH = 200;
    /** 空闲等待时长，保证低峰期日志也能及时落库 */
    private static final long IDLE_WAIT_MS = 200L;
    /** 整批写库失败后的最大重试次数（指数退避） */
    private static final int BATCH_RETRY = 3;
    /** 指数退避的基础等待时长（毫秒） */
    private static final long RETRY_BASE_MS = 100L;
    /** 关闭时等待队列落库的总时长，超时后中断写线程 */
    private static final long SHUTDOWN_TIMEOUT_MS = 15_000L;
    /** 丢弃/降级告警的最小间隔，避免刷日志 */
    private static final long WARN_INTERVAL_MS = 5_000L;
    /** 补录文件回放的最小间隔 */
    private static final long SPILL_REPLAY_INTERVAL_MS = 60_000L;
    /** 补录文件单轮最多回放的行数，避免一次读入过多数据阻塞新日志入队 */
    private static final int SPILL_REPLAY_LIMIT = 2000;
    /** 补录文件名前缀 */
    private static final String SPILL_PREFIX = "log-spill-";
    /** 补录行中的日志类型标记 */
    private static final String SPILL_TYPE_OP = "op";
    private static final String SPILL_TYPE_ACCESS = "access";
    /** 补录文件名中的日期格式 */
    private static final DateTimeFormatter SPILL_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>(MAX_QUEUE);
    /**
     * 延迟准备入队的日志：采集线程只做轻量入队（不压缩正文、不转存文件），
     * 租户上下文恢复与正文压缩/转存统一由写线程在出队时完成
     *
     * @param compId 日志所属公司/租户（写线程恢复上下文用）
     * @param entity 访问/操作日志实体
     */
    public record Deferred(Long compId, Object entity) {
    }

    /**
     * 出队前的准备回调（由 LogService 注入：恢复租户上下文 + 正文压缩/转存）；
     * 为 null 时按已准备好的实体直接写库
     */
    private volatile BiConsumer<Long, Object> preparer;

    /**
     * 设置出队准备回调（由 LogService 注入：恢复租户上下文 + 正文压缩/转存）
     *
     * @param preparer 准备回调
     */
    public void setPreparer(BiConsumer<Long, Object> preparer) {
        this.preparer = preparer;
    }
    /** 访问日志被丢弃条数（含队列满丢弃与写库重试后仍失败） */
    private final AtomicLong droppedAccess = new AtomicLong();
    /** 降级写入本地补录文件的条数 */
    private final AtomicLong spilled = new AtomicLong();
    /** 补录文件追加锁，调用线程与写线程可能同时降级写文件 */
    private final Object spillLock = new Object();
    /** 上一次告警时间（毫秒），按速率而非条数控制告警 */
    private volatile long lastWarnAt;
    /** 上一次回放补录文件的时间（毫秒） */
    private volatile long lastReplayAt;
    /** 写线程是否继续工作；置为 false 后写线程把队列排空即退出 */
    private volatile boolean running = true;
    private volatile EasyEntityQuery db;
    private volatile Thread writer;

    @Inject("${" + ConfigKey.LOG_SPILL_DIR + ":logs}")
    protected String spillDir = "logs";

    /**
     * 日志库就绪后启动写线程（由 LogService 在初始化时调用）
     *
     * @param logDb 日志库入口
     */
    public void start(EasyEntityQuery logDb) {

        db = logDb;
        running = true;
        writer = Thread.ofVirtual().name("log-batch-writer").start(this::loop);
    }

    /**
     * 入队一条待写日志
     *
     * @param entity      日志实体
     * @param discardable 队列满时是否允许丢弃：访问日志为 true（丢弃并计数告警）；
     *                    操作日志为 false（调用线程同步写库，失败再降级写本地补录文件）
     * @return 是否已受理，false 表示该条日志已被丢弃
     */
    public boolean enqueue(Object entity, boolean discardable) {

        if (entity == null) {
            return false;
        }
        if (running && db != null && queue.offer(entity)) {
            return true;
        }
        if (discardable) {
            long total = droppedAccess.incrementAndGet();
            warnRateLimited("==> 访问日志写队列已满，已丢弃[{}]条", total);
            return false;
        }
        //操作日志是审计证据，不允许静默丢弃：直接在当前线程写库
        var prepared = prepare(entity);
        if (!running || db == null) {
            return spill(prepared);
        }
        if (insertOne(prepared)) {
            return true;
        }
        return spill(prepared);
    }

    @Destroy
    public void stop() {

        running = false;
        var current = writer;
        if (current == null) {
            return;
        }
        try {
            current.join(SHUTDOWN_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (current.isAlive()) {
            log.warn("==> 日志写线程在关闭等待[{}ms]内未排空队列，剩余[{}]条转入中断退出",
                    SHUTDOWN_TIMEOUT_MS, queue.size());
            current.interrupt();
        }
    }

    private void loop() {

        var batch = new ArrayList<Object>(MAX_BATCH);
        while (true) {
            try {
                //关闭阶段不再等待空闲，直接把队列排空；平时按 IDLE_WAIT_MS 轮询
                var first = running ? queue.poll(IDLE_WAIT_MS, TimeUnit.MILLISECONDS) : queue.poll();
                if (first == null) {
                    if (!running) {
                        break;
                    }
                    replaySpillIfDue();
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, MAX_BATCH - 1);
                flush(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable e) {
                log.error("==> 日志批量写入失败", e);
            } finally {
                batch.clear();
            }
        }
        if (!queue.isEmpty()) {
            log.warn("==> 日志写线程退出时队列仍有[{}]条未落库", queue.size());
        }
    }

    private void flush(List<Object> batch) {

        var opRows = new ArrayList<Object>();
        var accessRows = new ArrayList<Object>();
        for (var item : batch) {
            //正文压缩/转存放到写线程出队时做，采集线程只负责轻量入队
            var prepared = prepare(item);
            if (prepared instanceof SysOpLogEntity) {
                opRows.add(prepared);
            } else if (prepared instanceof SysAccessLogEntity) {
                accessRows.add(prepared);
            }
        }
        persist(opRows, false);
        persist(accessRows, true);
    }

    /**
     * 出队/降级写库前物化延迟日志：恢复租户上下文并由回调完成正文压缩与转存；
     * 回调缺失或失败时按未物化实体继续写库（正文相关列不参与持久化，不阻断审计记录）
     *
     * @param item 队列元素，可能是 Deferred 或已物化实体
     * @return 已物化的实体
     */
    private Object prepare(Object item) {

        if (!(item instanceof Deferred deferred)) {
            return item;
        }
        var current = preparer;
        if (current != null) {
            try {
                current.accept(deferred.compId(), deferred.entity());
            } catch (Throwable e) {
                log.error("==> 日志正文物化失败，按未物化实体写库", e);
            }
        }
        return deferred.entity();
    }

    /**
     * 先整批写库（带指数退避重试），整批仍失败则拆单条重试，避免一条坏数据拖垮整批；
     * 单条也失败的降级写入本地补录文件，访问日志在补录也失败时计入丢弃数
     *
     * @param rows        待写行
     * @param discardable 是否允许丢弃（访问日志）
     */
    private void persist(List<Object> rows, boolean discardable) {

        if (rows.isEmpty()) {
            return;
        }
        if (insertBatch(rows)) {
            return;
        }
        int lost = 0;
        for (var row : rows) {
            if (insertOne(row)) {
                continue;
            }
            if (spill(row)) {
                continue;
            }
            lost++;
            if (discardable) {
                droppedAccess.incrementAndGet();
            }
        }
        if (lost > 0) {
            warnRateLimited("==> 日志补录文件写入失败，本次丢弃[{}]条", lost);
        }
    }

    /**
     * 整批写库，失败按指数退避重试
     *
     * @param rows 同一类型的日志行
     * @return 是否写入成功
     */
    private boolean insertBatch(List<Object> rows) {

        for (int attempt = 0; attempt <= BATCH_RETRY; attempt++) {
            try {
                insertRows(rows);
                return true;
            } catch (Throwable e) {
                if (attempt >= BATCH_RETRY) {
                    log.error("==> 日志批量写入失败（已重试[{}]次），改为单条重试,行数:{}", BATCH_RETRY, rows.size(), e);
                    return false;
                }
                sleepQuietly(RETRY_BASE_MS << attempt);
            }
        }
        return false;
    }

    private void insertRows(List<Object> rows) {

        if (rows.getFirst() instanceof SysOpLogEntity) {
            var opLogs = new ArrayList<SysOpLogEntity>(rows.size());
            for (var row : rows) {
                if (row instanceof SysOpLogEntity opLog) {
                    opLogs.add(opLog);
                }
            }
            db.insertable(opLogs).batch().configure(c -> c.setPrintSQL(false)).executeRows();
        } else {
            var accessLogs = new ArrayList<SysAccessLogEntity>(rows.size());
            for (var row : rows) {
                if (row instanceof SysAccessLogEntity accessLog) {
                    accessLogs.add(accessLog);
                }
            }
            db.insertable(accessLogs).batch().configure(c -> c.setPrintSQL(false)).executeRows();
        }
    }

    private boolean insertOne(Object row) {

        var current = db;
        if (current == null) {
            return false;
        }
        try {
            if (row instanceof SysOpLogEntity opLog) {
                current.insertable(opLog).configure(c -> c.setPrintSQL(false)).executeRows();
            } else if (row instanceof SysAccessLogEntity accessLog) {
                current.insertable(accessLog).configure(c -> c.setPrintSQL(false)).executeRows();
            }
            return true;
        } catch (Throwable e) {
            log.warn("==> 日志单条写入失败，转本地补录", e);
            return false;
        }
    }

    /**
     * 降级写入按天滚动的本地补录文件（logs/log-spill-yyyyMMdd.jsonl）
     *
     * @param entity 日志实体
     * @return 是否写入成功
     */
    private boolean spill(Object entity) {

        Path file = Paths.get(spillDir, SPILL_PREFIX + LocalDate.now().format(SPILL_DATE) + ".jsonl");
        try {
            //每行形如 op<TAB>{实体JSON}：JSON 由序列化器转义，正文中不会出现裸制表符，按首个制表符切分安全
            String type = entity instanceof SysOpLogEntity ? SPILL_TYPE_OP : SPILL_TYPE_ACCESS;
            String line = type + "\t" + JsonUtils.serialize(entity);
            synchronized (spillLock) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            long total = spilled.incrementAndGet();
            warnRateLimited("==> 日志写库失败，已降级写入本地补录文件[{}]，累计[{}]条", file, total);
            return true;
        } catch (Throwable e) {
            log.error("==> 日志降级写入本地补录文件失败:{}", file, e);
            return false;
        }
    }

    /**
     * 空闲时按间隔回放历史补录文件（当天的文件仍在追加，留到次日回放）
     */
    private void replaySpillIfDue() {

        var now = System.currentTimeMillis();
        if (now - lastReplayAt < SPILL_REPLAY_INTERVAL_MS) {
            return;
        }
        lastReplayAt = now;
        if (db == null) {
            return;
        }
        Path dir = Paths.get(spillDir);
        if (!Files.isDirectory(dir)) {
            return;
        }
        String today = SPILL_PREFIX + LocalDate.now().format(SPILL_DATE) + ".jsonl";
        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith(SPILL_PREFIX) && name.endsWith(".jsonl") && !name.equals(today);
                    })
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (Throwable e) {
            log.warn("==> 扫描日志补录文件失败:{}", dir, e);
            return;
        }
        for (Path file : files) {
            if (!running) {
                return;
            }
            replay(file);
        }
    }

    /**
     * 回放单个补录文件：只处理文件前 {@link #SPILL_REPLAY_LIMIT} 行，成功写库后删除文件，
     * 未回放的行重写回文件，写库失败时保留整个文件等下一轮
     *
     * @param file 补录文件
     */
    private void replay(Path file) {

        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            log.warn("==> 读取日志补录文件失败:{}", file, e);
            return;
        }
        if (lines.isEmpty()) {
            deleteQuietly(file);
            return;
        }
        var opRows = new ArrayList<Object>();
        var accessRows = new ArrayList<Object>();
        var opLines = new ArrayList<String>();
        var accessLines = new ArrayList<String>();
        var rest = new ArrayList<String>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i >= SPILL_REPLAY_LIMIT) {
                rest.add(line);
                continue;
            }
            Object entity = parseSpillLine(line);
            if (entity instanceof SysOpLogEntity) {
                opRows.add(entity);
                opLines.add(line);
            } else if (entity instanceof SysAccessLogEntity) {
                accessRows.add(entity);
                accessLines.add(line);
            }
        }
        boolean opOk = opRows.isEmpty() || insertBatch(opRows);
        boolean accessOk = accessRows.isEmpty() || insertBatch(accessRows);
        if (!opOk || !accessOk) {
            //写库失败的分组按原样写回文件，已成功的分组不再重复回放
            var remaining = new ArrayList<String>();
            if (!opOk) {
                remaining.addAll(opLines);
            }
            if (!accessOk) {
                remaining.addAll(accessLines);
            }
            remaining.addAll(rest);
            log.warn("==> 日志补录失败[{}]条，保留文件下轮重试:{}", remaining.size(), file);
            rewrite(file, remaining);
            return;
        }
        if (rest.isEmpty()) {
            deleteQuietly(file);
        } else {
            rewrite(file, rest);
        }
    }

    private Object parseSpillLine(String line) {

        if (line == null || line.isEmpty()) {
            return null;
        }
        int index = line.indexOf('\t');
        if (index <= 0) {
            log.warn("==> 日志补录文件存在格式异常的行，已跳过");
            return null;
        }
        String type = line.substring(0, index);
        String json = line.substring(index + 1);
        try {
            if (SPILL_TYPE_OP.equals(type)) {
                return JsonUtils.deserialize(json, SysOpLogEntity.class);
            }
            return JsonUtils.deserialize(json, SysAccessLogEntity.class);
        } catch (Throwable e) {
            log.warn("==> 日志补录文件存在无法解析的行，已跳过", e);
            return null;
        }
    }

    private void rewrite(Path file, List<String> lines) {

        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.write(tmp, lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable e) {
            log.warn("==> 重写日志补录文件失败:{}", file, e);
            deleteQuietly(tmp);
        }
    }

    private void deleteQuietly(Path file) {

        try {
            Files.deleteIfExists(file);
        } catch (Throwable e) {
            log.warn("==> 删除日志补录文件失败:{}", file, e);
        }
    }

    private void sleepQuietly(long millis) {

        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 按时间间隔限流的告警，避免高峰期刷日志
     *
     * @param format 日志格式
     * @param args   参数
     */
    private void warnRateLimited(String format, Object... args) {

        var now = System.currentTimeMillis();
        if (now - lastWarnAt < WARN_INTERVAL_MS) {
            return;
        }
        lastWarnAt = now;
        log.warn(format, args);
    }
}
