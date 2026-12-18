package com.openloom.core.service.impl.ai;

import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.LockType;
import com.openloom.common.exception.LockException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.ai.SysAiKbChunkEntity;
import com.openloom.core.domain.ai.SysAiKbChunkVectorDTO;
import com.openloom.core.domain.ai.SysAiKbEntity;
import com.openloom.core.domain.ai.VectorHit;
import com.openloom.core.domain.ai.proxy.SysAiKbEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.ai.IAiVectorIndexService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.VectorCodec;
import io.github.jbellis.jvector.disk.ReaderSupplierFactory;
import io.github.jbellis.jvector.graph.GraphIndexBuilder;
import io.github.jbellis.jvector.graph.GraphSearcher;
import io.github.jbellis.jvector.graph.ImmutableGraphIndex;
import io.github.jbellis.jvector.graph.ListRandomAccessVectorValues;
import io.github.jbellis.jvector.graph.disk.OnDiskGraphIndex;
import io.github.jbellis.jvector.graph.similarity.DefaultSearchScoreProvider;
import io.github.jbellis.jvector.util.Bits;
import io.github.jbellis.jvector.vector.VectorSimilarityFunction;
import io.github.jbellis.jvector.vector.VectorizationProvider;
import io.github.jbellis.jvector.vector.types.VectorFloat;
import io.github.jbellis.jvector.vector.types.VectorTypeSupport;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI向量索引服务
 * 向量与文本以关系库为权威数据，内存HNSW索引（jvector）为可再生的派生结构：
 * 索引快照经文件服务托管（save/readFile/delete），随部署形态自动获得多实例共享能力，快照缺失/损坏/落后时按库数据自动重建；
 * 检索时快照未就绪自动降级为全量精确计算，保证结果始终基于当前库数据
 */
@XSlf4j
@Component
@Valid
public class AiVectorIndexService extends BaseService<SysAiKbEntity, SysAiKbEntityProxy> implements IAiVectorIndexService {
    /**
     * 图的最大连接数（构建参数，变更须同步调整指纹）
     */
    private static final int MAX_DEGREE = 16;
    /**
     * 建图搜索束宽（构建参数，变更须同步调整指纹）
     */
    private static final int BEAM_WIDTH = 100;
    /**
     * 邻居溢出比例（构建参数，变更须同步调整指纹）
     */
    private static final float NEIGHBOR_OVERFLOW = 1.2f;
    /**
     * 邻居多样性剪枝参数（构建参数，变更须同步调整指纹）
     */
    private static final float ALPHA = 1.2f;
    /**
     * 读向量与全量检索的分页大小
     */
    private static final int READ_PAGE_SIZE = 500;
    /**
     * 索引快照构建的全局并发上限（建图为CPU密集操作）
     */
    private static final int MAX_CONCURRENT_BUILDS = 2;
    /**
     * 未配置内存索引句柄上限时的默认值
     */
    private static final int DEFAULT_MAX_INDEXES = 8;
    /**
     * 未配置单库知识块数上限时的默认值
     */
    private static final int DEFAULT_MAX_CHUNKS = 50000;
    /**
     * 索引不可用时全量兜底检索的知识块数上限：超过即快速失败，避免逐页拉全库向量拖垮问答
     */
    private static final int MAX_BRUTE_FORCE_CHUNKS = 20000;
    /**
     * 退休句柄的延迟关闭时间（毫秒）：留出在途检索放下引用的窗口
     */
    private static final long HANDLE_CLOSE_DELAY_MS = 1000L;
    /**
     * 知识库状态短缓存有效期（毫秒）：两次重建之间状态几乎不变，避免检索 QPS 1:1 穿透到数据库
     */
    private static final long STATE_CACHE_TTL_MS = 5_000L;
    /**
     * 索引重建触发冷却窗口（毫秒）：同一知识库在窗口内只触发一次（force 重建同样受限）
     */
    private static final long REBUILD_COOLDOWN_MS = 60_000L;
    /**
     * 连续失败的最大指数退避时长（毫秒）
     */
    private static final long REBUILD_BACKOFF_MAX_MS = 10 * 60_000L;
    /**
     * 连续失败告警阈值：达到后按 error 级别告警
     */
    private static final int REBUILD_FAILURE_ALERT_THRESHOLD = 3;
    /**
     * 同库快照加载单飞的等待上限（毫秒）：超过则由本次检索自行降级为全量精确计算
     */
    private static final long LOAD_WAIT_TIMEOUT_MS = 30_000L;
    /**
     * 全量兜底检索的并发上限：保护数据库连接池与CPU，避免索引不可用时并发检索把库打满
     */
    private static final int MAX_CONCURRENT_BRUTE_FORCE = 4;
    /**
     * 全量兜底检索等待并发许可的时长（毫秒），超时快速失败
     */
    private static final long BRUTE_FORCE_WAIT_MS = 2000L;
    /**
     * 向量类型支持持有器：首次使用时初始化，避免 jvector 静态初始化（约1.3秒）进入启动关键路径
     */
    private static final class VectorTypeSupportHolder {
        private static final VectorTypeSupport INSTANCE = VectorizationProvider.getInstance().getVectorTypeSupport();
    }

    /**
     * 获取向量类型支持（jvector按运行环境自动选择最优实现，含降级兜底；首次调用完成初始化）
     *
     * @return 向量类型支持
     */
    private static VectorTypeSupport vectorTypeSupport() {
        return VectorTypeSupportHolder.INSTANCE;
    }

    /**
     * 后台预热向量类型支持（启动完成后调用，提前触发 jvector 初始化）
     */
    public static void prewarmVectorSupport() {
        vectorTypeSupport();
    }
    @Inject
    protected IFileService fileService;
    @Inject
    protected IConfigService configService;

    /**
     * 内存索引句柄（LRU：超上限时淘汰最久未用的句柄，仅释放内存；快照仍在文件服务中）
     * 淘汰动作只标记退休并投递后台关闭，绝不在缓存锁内释放 mmap，也不打断在途检索持有的引用
     */
    private final Map<Long, IndexHandle> handles = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, IndexHandle> eldest) {
            if (size() > getMaxIndexes()) {
                eldest.getValue().retire();
                return true;
            }
            return false;
        }
    });

    /**
     * 退休句柄的关闭线程（单线程）：延迟执行并二次校验引用计数，避免与在途检索的 mmap 读取竞争
     */
    private static final class HandleCloser {
        private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(task -> {
            var thread = new Thread(task, "ai-vector-index-close");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 集群锁服务：索引构建单飞跨节点生效（本机 ReentrantLock 只能拦同一 JVM 内的并发）
     */
    @Inject
    protected ILockService lockService;

    /**
     * 索引快照构建并发信号量
     */
    private final Semaphore rebuildSemaphore = new Semaphore(MAX_CONCURRENT_BUILDS);
    /**
     * 全量兜底检索并发信号量（索引不可用时的降级路径同样需要限流）
     */
    private final Semaphore bruteForceSemaphore = new Semaphore(MAX_CONCURRENT_BRUTE_FORCE);
    /**
     * 知识库状态短缓存（kbId → 状态快照）：重建/发布/失效时主动清除
     */
    private final Map<Long, StateSnapshot> stateCache = new ConcurrentHashMap<>();
    /**
     * 同库快照加载单飞表（kbId → 正在加载的结果）：并发检索只让一个线程真正加载索引文件
     */
    private final Map<Long, CompletableFuture<IndexHandle>> loadFlights = new ConcurrentHashMap<>();
    /**
     * 索引重建触发状态表（kbId → 冷却窗口/在途标记/连续失败计数）
     */
    private final Map<Long, RebuildState> rebuildStates = new ConcurrentHashMap<>();

    /**
     * 知识库状态快照（含过期时刻）
     *
     * @param kb       知识库实体
     * @param expireAt 过期时刻（epoch 毫秒）
     */
    private record StateSnapshot(SysAiKbEntity kb, long expireAt) {
    }

    /**
     * 索引重建触发状态：进程内单飞标记、下次允许触发时刻与连续失败计数
     */
    private static final class RebuildState {
        private final AtomicBoolean inFlight = new AtomicBoolean(false);
        private final AtomicLong nextAllowedAt = new AtomicLong(0L);
        private final AtomicInteger failures = new AtomicInteger(0);
    }

    /**
     * 索引重建执行结果
     */
    private enum RebuildOutcome {
        /**
         * 本节点完成构建发布
         */
        BUILT,
        /**
         * 其他节点持有构建锁，本次跳过
         */
        SKIPPED,
        /**
         * 构建过程失败
         */
        FAILED
    }

    @Override
    public void warmup(Long kbId) {
        triggerRebuildAsync(kbId, false);
    }

    @Override
    public void invalidate(Long kbId) {
        removeAndClose(kbId);
        invalidateState(kbId);
        //数据已变更：解除重建冷却让新快照尽快生成（失败计数保留，退回指数退避仍然生效）
        var state = rebuildStates.get(kbId);
        if (state != null) {
            state.nextAllowedAt.set(0L);
        }
    }

    @Override
    public void releaseSnapshotFile(Long fileId) {
        deleteFileIfUnreferenced(fileId);
    }

    @Override
    @NonNull
    public List<VectorHit> search(Long kbId, float[] queryVector, int topK, double minScore) {
        if (queryVector == null || queryVector.length == 0 || topK < 1) {
            return List.of();
        }
        IndexHandle handle = null;
        try {
            handle = getHandle(kbId);
            if (handle != null) {
                return searchByIndex(handle, queryVector, topK, minScore);
            }
        } catch (Throwable e) {
            // 句柄疑似失效（快照文件丢失/损坏）：释放句柄，下次检索重新加载或重建
            log.warn("AI知识库[{}]索引检索异常，本次降级为全量精确检索：{}", kbId, e.getMessage());
            removeAndClose(kbId);
        } finally {
            if (handle != null) {
                // 释放引用：句柄已被淘汰时由关闭线程在引用归零后释放 mmap，检索线程不再触碰已关闭句柄
                handle.release();
            }
        }
        return bruteForceSearch(kbId, queryVector, topK, minScore);
    }

    /**
     * 获取知识库的可用索引句柄（内存命中→加载快照→触发异步重建，逐级兜底）
     * 返回的句柄已持有一次引用，调用方检索结束后必须 {@link IndexHandle#release()}
     *
     * @param kbId 知识库id
     * @return 索引句柄，暂不可用时返回null（本次检索走全量精确计算）
     */
    private IndexHandle getHandle(Long kbId) {
        var kb = readKbState(kbId);
        if (kb == null || kb.getDim() == null) {
            return null;
        }
        var fingerprint = computeFingerprint(kb);
        var cached = acquireCached(kbId, fingerprint);
        if (cached != null) {
            return cached;
        }
        if (kb.getIndexFileId() == null || !Objects.equals(kb.getIndexFingerprint(), fingerprint)) {
            // 快照未就绪或落后于当前数据：触发异步构建，本次走全量精确计算
            triggerRebuildAsync(kbId, false);
            return null;
        }
        try {
            var loaded = loadHandleSingleFlight(kb, fingerprint);
            if (loaded != null) {
                var published = publishHandle(kbId, loaded, true);
                if (published != null) {
                    return published;
                }
            }
        } catch (Throwable e) {
            log.warn("AI知识库[{}]索引快照加载失败，将强制重建：{}", kbId, e.getMessage());
        }
        // 快照不可用（损坏/节点数不一致/加载期间数据变化）：强制重建破局（受冷却窗口与指数退避约束）
        triggerRebuildAsync(kbId, true);
        return null;
    }

    /**
     * 同库快照加载单飞：同一知识库的并发检索只由首个线程真正加载索引文件，其余线程等待并复用结果，
     * 避免索引刚重建完成/句柄被 LRU 淘汰后 N 个并发检索各自 mmap 一遍几百 MB 的快照文件。
     *
     * @param kb          知识库实体
     * @param fingerprint 当前数据指纹（等待方以此校验结果是否可用）
     * @return 索引句柄（未加引用），加载失败或结果不匹配时返回null
     * @throws IOException 快照文件不可读取（由首个加载线程抛出）
     */
    private IndexHandle loadHandleSingleFlight(SysAiKbEntity kb, String fingerprint) throws IOException {
        var kbId = kb.getId();
        var future = new CompletableFuture<IndexHandle>();
        var existing = loadFlights.putIfAbsent(kbId, future);
        if (existing != null) {
            //等待方：拿不到结果就本次降级，不重复加载
            try {
                var shared = existing.get(LOAD_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                if (shared == null || shared.retiring || !Objects.equals(shared.fingerprint, fingerprint)) {
                    return null;
                }
                return shared;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (TimeoutException e) {
                log.debug("AI知识库[{}]索引快照加载等待超时，本次降级为全量精确检索", kbId);
                return null;
            } catch (Throwable e) {
                log.debug("AI知识库[{}]索引快照加载等待失败，本次降级为全量精确检索：{}", kbId, e.getMessage());
                return null;
            }
        }
        try {
            var loaded = loadHandle(kb, fingerprint);
            future.complete(loaded);
            return loaded;
        } catch (IOException | RuntimeException e) {
            future.completeExceptionally(e);
            throw e;
        } catch (Error e) {
            future.completeExceptionally(e);
            throw e;
        } finally {
            loadFlights.remove(kbId, future);
        }
    }

    /**
     * 从缓存获取已加引用的句柄（指纹过期的旧句柄就地移除并标记退休）
     *
     * @param kbId        知识库id
     * @param fingerprint 当前数据指纹
     * @return 已加引用的句柄，缓存无可用句柄时返回null
     */
    private IndexHandle acquireCached(Long kbId, String fingerprint) {
        synchronized (handles) {
            var cached = handles.get(kbId);
            if (cached == null) {
                return null;
            }
            if (Objects.equals(cached.fingerprint, fingerprint) && cached.tryAcquire()) {
                return cached;
            }
            // 指纹已过期或句柄已退休：移出缓存并投递关闭，本次按加载路径重来
            handles.remove(kbId);
            cached.retire();
            return null;
        }
    }

    /**
     * 把句柄放入缓存（同一键的旧句柄标记退休；按需为本次检索加引用）
     *
     * @param kbId    知识库id
     * @param loaded  新加载的句柄
     * @param acquire 是否为新句柄加引用
     * @return 已加引用的句柄；acquire为true且新句柄放入后即被淘汰时返回null
     */
    private IndexHandle publishHandle(Long kbId, IndexHandle loaded, boolean acquire) {
        synchronized (handles) {
            var previous = handles.put(kbId, loaded);
            if (previous != null && previous != loaded) {
                previous.retire();
            }
            if (!acquire) {
                return loaded;
            }
            if (!loaded.tryAcquire()) {
                // 极端情况：放入即被淘汰，本次按不可用处理
                handles.remove(kbId);
                loaded.retire();
                return null;
            }
            return loaded;
        }
    }

    /**
     * 从快照文件加载索引句柄（读取块id序列，校验节点数与数据一致性）
     *
     * @param kb          知识库实体（含快照文件id）
     * @param fingerprint 当前数据指纹
     * @return 索引句柄，校验不一致时返回null
     * @throws IOException 快照文件不可读取
     */
    private IndexHandle loadHandle(SysAiKbEntity kb, String fingerprint) throws IOException {
        var chunkIds = readAllChunkIds(kb.getId());
        if (chunkIds.length == 0) {
            return null;
        }
        Path tempCopy = null;
        Path path;
        try {
            path = fileService.readFile(kb.getIndexFileId()).toPath();
        } catch (Throwable e) {
            // 文件服务未提供本地可读文件时（如远程存储实现），回退读取字节落临时副本
            var bytes = fileService.readBytes(kb.getIndexFileId());
            tempCopy = createTempFile(kb.getId());
            Files.write(tempCopy, bytes);
            path = tempCopy;
        }
        OnDiskGraphIndex index = null;
        try {
            index = OnDiskGraphIndex.load(ReaderSupplierFactory.open(path));
            // 复核：加载期间数据或快照文件可能已变化，放弃本次加载（须读最新状态，不能走短缓存）
            var kbAgain = readKbStateFresh(kb.getId());
            if (kbAgain == null
                    || !Objects.equals(computeFingerprint(kbAgain), fingerprint)
                    || !Objects.equals(kbAgain.getIndexFileId(), kb.getIndexFileId())) {
                closeQuietly(index, tempCopy);
                return null;
            }
            if (index.size(0) != chunkIds.length) {
                closeQuietly(index, tempCopy);
                return null;
            }
            return new IndexHandle(fingerprint, index, chunkIds, tempCopy);
        } catch (IOException e) {
            closeQuietly(index, tempCopy);
            throw e;
        } catch (RuntimeException e) {
            closeQuietly(index, tempCopy);
            throw e;
        }
    }

    /**
     * 基于内存索引执行向量检索（GraphSearcher非线程安全，每次查询独立创建）
     *
     * @param handle      索引句柄
     * @param queryVector 查询向量
     * @param topK        返回条数上限
     * @param minScore    最低相似度
     * @return 命中的知识块列表（按相似度降序）
     * @throws IOException 快照读取失败
     */
    private List<VectorHit> searchByIndex(IndexHandle handle, float[] queryVector, int topK, double minScore) throws IOException {
        var query = vectorTypeSupport().createFloatVector(queryVector);
        try (var searcher = new GraphSearcher(handle.index);
             var view = handle.index.getView()) {
            var scoreProvider = DefaultSearchScoreProvider.exact(query, VectorSimilarityFunction.COSINE, view);
            var result = searcher.search(scoreProvider, topK, (float) minScore, Bits.ALL);
            var hits = new ArrayList<VectorHit>(result.getNodes().length);
            for (var nodeScore : result.getNodes()) {
                if (nodeScore.score < minScore) {
                    continue;
                }
                hits.add(new VectorHit(handle.chunkIds[nodeScore.node], nodeScore.score));
            }
            return hits;
        }
    }

    /**
     * 全量精确检索（流式分页读取向量逐个计算相似度，索引入口不可用时的兜底路径）
     *
     * @param kbId        知识库id
     * @param queryVector 查询向量
     * @param topK        返回条数上限
     * @param minScore    最低相似度
     * @return 命中的知识块列表（按相似度降序）
     */
    private List<VectorHit> bruteForceSearch(Long kbId, float[] queryVector, int topK, double minScore) {
        //兜底全量检索是 O(块数) 的堆内计算：并发数受限，避免索引不可用时并发检索把数据库连接池与CPU打满
        boolean acquired;
        try {
            acquired = bruteForceSemaphore.tryAcquire(BRUTE_FORCE_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        AssertUtils.isTrue(acquired, "知识库向量索引暂不可用，且当前全量兜底检索并发已满，请稍后重试");
        try {
            return bruteForceSearchInternal(kbId, queryVector, topK, minScore);
        } finally {
            bruteForceSemaphore.release();
        }
    }

    /**
     * 全量精确检索主体（调用方已持有并发许可）
     *
     * @param kbId        知识库id
     * @param queryVector 查询向量
     * @param topK        返回条数上限
     * @param minScore    最低相似度
     * @return 命中的知识块列表（按相似度降序）
     */
    private List<VectorHit> bruteForceSearchInternal(Long kbId, float[] queryVector, int topK, double minScore) {
        //兜底全量检索是 O(块数) 的堆内计算：知识块过多时直接快速失败，提示等待索引重建，避免单次问答长时间占用线程
        long chunkCount = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.kbId().eq(kbId))
                .count();
        AssertUtils.isTrue(chunkCount <= MAX_BRUTE_FORCE_CHUNKS,
                "知识库向量索引暂不可用，且知识块数[" + chunkCount + "]超过全量兜底检索上限["
                        + MAX_BRUTE_FORCE_CHUNKS + "]，请等待索引重建完成或缩小知识库规模");
        var topHits = new PriorityQueue<VectorHit>(topK + 1, Comparator.comparingDouble(VectorHit::score));
        var offset = 0;
        while (true) {
            var page = db.queryable(SysAiKbChunkEntity.class)
                    .where(chunk -> chunk.kbId().eq(kbId))
                    .orderBy(chunk -> chunk.id().asc())
                    .select(chunk -> Select.of(SysAiKbChunkVectorDTO.class, chunk.FETCHER.id().vector()))
                    .limit(offset, READ_PAGE_SIZE)
                    .toList();
            for (var row : page) {
                var vector = VectorCodec.decode(row.getVector());
                if (vector == null || vector.length != queryVector.length) {
                    continue;
                }
                // 与索引检索统一得分口径：余弦相似度归一化到[0,1]
                var score = (1 + VectorCodec.cosine(queryVector, vector)) / 2;
                if (score < minScore) {
                    continue;
                }
                topHits.offer(new VectorHit(row.getId(), score));
                if (topHits.size() > topK) {
                    topHits.poll();
                }
            }
            if (page.size() < READ_PAGE_SIZE) {
                break;
            }
            offset += READ_PAGE_SIZE;
        }
        var hits = new ArrayList<>(topHits);
        hits.sort(Comparator.comparingDouble(VectorHit::score).reversed());
        return hits;
    }

    /**
     * 异步触发索引快照构建（透传公司租户上下文）。
     * <p>进程内单飞 + 冷却窗口：同一知识库在冷却窗口内只触发一次，构建进行中不再重复起线程；
     * force 重建（快照损坏等破局场景）同样受该门禁约束，避免故障时检索侧随 QPS 线性放大触发。</p>
     *
     * @param kbId  知识库id
     * @param force 是否跳过"快照已最新"检查强制重建（用于快照损坏等破局场景）
     */
    private void triggerRebuildAsync(Long kbId, boolean force) {
        var state = rebuildStates.computeIfAbsent(kbId, _ -> new RebuildState());
        long now = System.currentTimeMillis();
        long nextAllowedAt = state.nextAllowedAt.get();
        if (now < nextAllowedAt) {
            log.debug("AI知识库[{}]索引快照重建处于冷却/退避窗口（剩余{}ms），本次跳过", kbId, nextAllowedAt - now);
            return;
        }
        if (!state.inFlight.compareAndSet(false, true)) {
            log.debug("AI知识库[{}]索引快照重建已在本进程执行，本次跳过", kbId);
            return;
        }
        //进入执行前即占位冷却窗口：构建为分钟级，期间其他检索不再重复触发
        state.nextAllowedAt.set(now + REBUILD_COOLDOWN_MS);
        var compId = AuthSupport.getCompId();
        ThreadUtils.run(() -> {
            try {
                if (compId != null) {
                    AuthSupport.setCompId(compId);
                }
                var outcome = triggerRebuild(kbId, force);
                if (outcome == RebuildOutcome.FAILED) {
                    markRebuildFailed(kbId, state);
                } else if (outcome == RebuildOutcome.BUILT) {
                    state.failures.set(0);
                    //快照已更新：立即失效状态短缓存，让下一次检索直接命中新快照
                    invalidateState(kbId);
                }
            } catch (Throwable e) {
                log.warn("AI知识库[{}]索引快照构建任务执行失败（不影响检索，按退避重试）：{}", kbId, e.getMessage());
                markRebuildFailed(kbId, state);
            } finally {
                state.inFlight.set(false);
                AuthSupport.clear();
            }
        });
    }

    /**
     * 记录一次重建失败：连续失败指数退避（冷却窗口翻倍，上限10分钟），达到阈值按 error 告警
     *
     * @param kbId  知识库id
     * @param state 触发状态
     */
    private void markRebuildFailed(Long kbId, RebuildState state) {
        int failures = state.failures.incrementAndGet();
        long backoffMs = Math.min(REBUILD_BACKOFF_MAX_MS, REBUILD_COOLDOWN_MS << Math.min(failures - 1, 4));
        state.nextAllowedAt.set(System.currentTimeMillis() + backoffMs);
        if (failures >= REBUILD_FAILURE_ALERT_THRESHOLD) {
            log.error("[告警] AI知识库[{}]索引快照重建连续失败{}次，已进入指数退避（{}s后重试），"
                            + "检索将降级为全量精确计算，请检查知识块向量完整性与文件服务",
                    kbId, failures, backoffMs / 1000);
        } else {
            log.warn("AI知识库[{}]索引快照重建失败（第{}次），{}s后重试", kbId, failures, backoffMs / 1000);
        }
    }

    /**
     * 触发索引快照构建（集群单飞：同一知识库同一时刻只有一个节点在构建）
     *
     * @param kbId  知识库id
     * @param force 是否跳过"快照已最新"检查强制重建
     * @return 执行结果（完成/被其他节点持锁跳过/失败）
     */
    private RebuildOutcome triggerRebuild(Long kbId, boolean force) {
        var failure = new AtomicReference<Throwable>();
        try {
            //kbId 全局唯一，故锁key使用sys_前缀不拼接租户；构建耗时可能在分钟级，由锁服务的 watchdog 自动续期
            lockService.tryLock(LockKey.AI_KB_INDEX_BUILD + kbId, "AI知识库索引快照构建",
                    LockType.NORMAL, 1, TimeUnit.MILLISECONDS, () -> buildAndPublish(kbId, force, failure));
        } catch (LockException e) {
            //已有节点在构建同一知识库：本次跳过，其发布后由检索侧按指纹自动加载
            log.debug("AI知识库[{}]索引快照正在其他节点构建，本次跳过", kbId);
            return RebuildOutcome.SKIPPED;
        }
        return failure.get() == null ? RebuildOutcome.BUILT : RebuildOutcome.FAILED;
    }

    /**
     * 构建并发布索引快照（单飞锁内二次检查→读向量→建图→写临时文件→save托管→CAS登记→清理旧快照→写后预热）
     *
     * @param kbId    知识库id
     * @param force   是否跳过"快照已最新"检查强制重建
     * @param failure 失败记录（供调用方区分成功与失败）
     */
    private void buildAndPublish(Long kbId, boolean force, AtomicReference<Throwable> failure) {
        var kb = readKbStateFresh(kbId);
        if (kb == null || kb.getDim() == null) {
            return;
        }
        var fingerprint = computeFingerprint(kb);
        if (!force && Objects.equals(kb.getIndexFingerprint(), fingerprint) && kb.getIndexFileId() != null) {
            return;
        }
        var expectedFileId = kb.getIndexFileId();
        var chunkCount = countChunks(kbId);
        if (chunkCount == 0) {
            // 无向量数据：清理可能残留的旧快照（如知识库文档被清空）
            clearSnapshot(kbId, expectedFileId);
            return;
        }
        if (chunkCount > getMaxChunks()) {
            log.warn("AI知识库[{}]知识块数[{}]超过索引构建上限[{}]（配置项：{}），跳过索引快照构建，检索使用全量精确计算",
                    kbId, chunkCount, getMaxChunks(), ConfigKey.AI_INDEX_MAX_CHUNKS);
            return;
        }
        try {
            rebuildSemaphore.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            publishSnapshot(kb, fingerprint, expectedFileId);
        } catch (Throwable e) {
            failure.set(e);
            log.warn("AI知识库[{}]索引快照构建发布失败（不影响检索，后续自动重试）：{}", kbId, e.getMessage());
        } finally {
            rebuildSemaphore.release();
        }
    }

    /**
     * 执行快照构建与发布主体
     *
     * @param kb               知识库实体（构建开始时的状态）
     * @param fingerprint      构建开始时的数据指纹
     * @param expectedFileId   构建开始时的快照文件id（CAS期望值）
     * @throws IOException 临时文件读写或快照保存失败
     */
    private void publishSnapshot(SysAiKbEntity kb, String fingerprint, Long expectedFileId) throws IOException {
        var kbId = kb.getId();
        var vectorRows = readAllVectors(kbId);
        if (vectorRows.isEmpty()) {
            return;
        }
        // 构建期间数据可能已变化：放弃过期数据的构建，由下次检索按最新数据重建（须读最新状态）
        var kbAgain = readKbStateFresh(kbId);
        if (kbAgain == null || !Objects.equals(computeFingerprint(kbAgain), fingerprint)) {
            return;
        }
        var ravv = buildVectorValues(vectorRows, kb.getDim());
        var graph = buildGraph(ravv);
        var tempFile = createTempFile(kbId);
        Long newFileId;
        try {
            OnDiskGraphIndex.write(graph, ravv, tempFile);
            newFileId = fileService.save(tempFile.toFile(), "ai-kb-index-" + kbId + ".jvec", null);
        } finally {
            Files.deleteIfExists(tempFile);
        }
        // 比较并替换：仅当快照仍是构建开始时的那一份时才登记（防覆盖其他实例刚发布的新快照）
        var rows = casUpdateSnapshot(kbId, expectedFileId, newFileId, fingerprint);
        if (rows == 0) {
            deleteFileIfUnreferenced(newFileId);
            return;
        }
        if (expectedFileId != null && !expectedFileId.equals(newFileId)) {
            deleteFileIfUnreferenced(expectedFileId);
        }
        //快照登记已变更：失效状态短缓存，避免检索侧继续看到旧指纹
        invalidateState(kbId);
        log.info("AI知识库[{}]索引快照已发布（节点数：{}）", kbId, vectorRows.size());
        warmupHandle(kbId);
    }

    /**
     * 组装向量内存列表（校验维度与知识库配置一致）
     *
     * @param rows 知识块向量行（按id升序）
     * @param dim  向量维度
     * @return jvector向量视图
     */
    private ListRandomAccessVectorValues buildVectorValues(List<SysAiKbChunkVectorDTO> rows, int dim) {
        var vectors = new ArrayList<VectorFloat<?>>(rows.size());
        for (var row : rows) {
            var vector = VectorCodec.decode(row.getVector());
            AssertUtils.isTrue(vector != null && vector.length == dim,
                    "知识块[" + row.getId() + "]的向量缺失或维度与知识库配置不一致，无法构建索引快照");
            vectors.add(vectorTypeSupport().createFloatVector(vector));
        }
        return new ListRandomAccessVectorValues(vectors, dim);
    }

    /**
     * 构建HNSW图（构建完成后图与构建器资源已全部内联，可独立序列化）
     *
     * @param ravv 向量视图
     * @return 不可变图索引
     * @throws IOException 构建器资源关闭失败
     */
    private ImmutableGraphIndex buildGraph(ListRandomAccessVectorValues ravv) throws IOException {
        var builder = GraphIndexBuilder.builder(ravv, VectorSimilarityFunction.COSINE, MAX_DEGREE)
                .withBeamWidth(BEAM_WIDTH)
                .withNeighborOverflow(NEIGHBOR_OVERFLOW)
                .withAlpha(ALPHA)
                .build();
        try {
            return builder.build(ravv);
        } finally {
            builder.close();
        }
    }

    /**
     * 计算数据指纹（向量化模型+维度+相似度+数据版本+库格式版本+构建参数，任一变化即判定快照过期）
     *
     * @param kb 知识库实体
     * @return 指纹（md5）
     */
    private String computeFingerprint(SysAiKbEntity kb) {
        return HashUtils.md5("v1|model=" + kb.getEmbeddingModelId()
                + "|dim=" + kb.getDim()
                + "|sim=COSINE|rev=" + kb.getVectorRev()
                + "|lib=" + OnDiskGraphIndex.CURRENT_VERSION
                + "|m=" + MAX_DEGREE
                + "|beam=" + BEAM_WIDTH
                + "|overflow=" + NEIGHBOR_OVERFLOW
                + "|alpha=" + ALPHA);
    }

    /**
     * CAS登记新快照（仅当快照文件仍为构建开始时的期望值时才更新，防并发覆盖）
     *
     * @param kbId           知识库id
     * @param expectedFileId 期望的当前快照文件id（null表示期望无快照）
     * @param newFileId      新快照文件id
     * @param fingerprint    新快照对应的数据指纹
     * @return 受影响行数（0表示期望值已被其他实例变更，本次发布放弃）
     */
    private long casUpdateSnapshot(Long kbId, Long expectedFileId, Long newFileId, String fingerprint) {
        var updatable = db.updatable(SysAiKbEntity.class)
                .setColumns(kb -> {
                    kb.indexFileId().set(newFileId);
                    kb.indexFingerprint().set(fingerprint);
                    kb.indexUpdatedTime().set(LocalDateTime.now());
                })
                .where(kb -> kb.id().eq(kbId));
        if (expectedFileId == null) {
            updatable = updatable.where(kb -> kb.indexFileId().isNull());
        } else {
            updatable = updatable.where(kb -> kb.indexFileId().eq(expectedFileId));
        }
        return updatable.executeRows();
    }

    /**
     * 清空知识库的快照登记并释放旧快照文件（无向量数据时调用）
     *
     * @param kbId           知识库id
     * @param expectedFileId 期望的当前快照文件id
     */
    private void clearSnapshot(Long kbId, Long expectedFileId) {
        if (expectedFileId == null) {
            return;
        }
        var rows = db.updatable(SysAiKbEntity.class)
                .setColumns(kb -> {
                    kb.indexFileId().set((Long) null);
                    kb.indexFingerprint().set((String) null);
                    kb.indexUpdatedTime().set((LocalDateTime) null);
                })
                .where(kb -> kb.id().eq(kbId))
                .where(kb -> kb.indexFileId().eq(expectedFileId))
                .executeRows();
        if (rows > 0) {
            invalidateState(kbId);
            deleteFileIfUnreferenced(expectedFileId);
        }
    }

    /**
     * 删除无引用的快照文件（文件为全局内容去重存储，可能跨租户共享，引用检查须忽略租户过滤）
     *
     * @param fileId 快照文件id，可为null
     */
    private void deleteFileIfUnreferenced(Long fileId) {
        if (fileId == null) {
            return;
        }
        //旧快照延迟删除：给正在读取旧快照的其他节点留出宽限窗口，到期后再做引用检查
        ThreadUtils.runDelay(() -> {
            try {
                var referenced = db.queryable(SysAiKbEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysAiKbEntity.class))))
                        .where(kb -> kb.indexFileId().eq(fileId))
                        .count() > 0;
                if (referenced) {
                    return;
                }
                fileService.delete(fileId);
            } catch (Throwable e) {
                log.warn("索引快照文件[{}]清理失败（交由文件回收机制处理）：{}", fileId, e.getMessage());
            }
        }, 60_000L);
    }

    /**
     * 快照发布后的内存预热（加载句柄，使后续检索直接命中内存索引）
     *
     * @param kbId 知识库id
     */
    private void warmupHandle(Long kbId) {
        try {
            var kb = readKbState(kbId);
            if (kb == null || kb.getDim() == null || kb.getIndexFileId() == null) {
                return;
            }
            var fingerprint = computeFingerprint(kb);
            if (!Objects.equals(kb.getIndexFingerprint(), fingerprint)) {
                return;
            }
            var loaded = loadHandle(kb, fingerprint);
            if (loaded != null) {
                publishHandle(kbId, loaded, false);
            }
        } catch (Throwable e) {
            log.warn("AI知识库[{}]索引快照写后预热失败（不影响检索，首次检索时加载）：{}", kbId, e.getMessage());
        }
    }

    /**
     * 读取知识库当前状态（带短 TTL 本地缓存）：检索路径每次问答可能多次取状态，
     * 状态在两次重建之间几乎不变，缓存可避免检索 QPS 与数据库 QPS 呈 1:1 关系
     *
     * @param kbId 知识库id
     * @return 知识库实体，不存在返回null
     */
    private SysAiKbEntity readKbState(Long kbId) {
        var snapshot = stateCache.get(kbId);
        if (snapshot != null && snapshot.expireAt > System.currentTimeMillis()) {
            return snapshot.kb;
        }
        return readKbStateFresh(kbId);
    }

    /**
     * 读取知识库当前状态（直查数据库并刷新短缓存，用于构建/加载前后的强一致复核）
     *
     * @param kbId 知识库id
     * @return 知识库实体，不存在返回null
     */
    private SysAiKbEntity readKbStateFresh(Long kbId) {
        var kb = db.queryable(SysAiKbEntity.class).whereById(kbId).firstOrNull();
        if (kb == null) {
            stateCache.remove(kbId);
        } else {
            stateCache.put(kbId, new StateSnapshot(kb, System.currentTimeMillis() + STATE_CACHE_TTL_MS));
        }
        return kb;
    }

    /**
     * 失效知识库状态短缓存（快照发布/失效/清理后调用）
     *
     * @param kbId 知识库id
     */
    private void invalidateState(Long kbId) {
        stateCache.remove(kbId);
    }

    /**
     * 统计知识库知识块数量
     *
     * @param kbId 知识库id
     * @return 知识块数量
     */
    private long countChunks(Long kbId) {
        return db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.kbId().eq(kbId))
                .count();
    }

    /**
     * 按id升序读取知识库全部块id（索引节点序号与块id序列一一对应，重建与加载两侧口径一致）
     *
     * @param kbId 知识库id
     * @return 块id数组
     */
    private long[] readAllChunkIds(Long kbId) {
        var ids = db.queryable(SysAiKbChunkEntity.class)
                .where(chunk -> chunk.kbId().eq(kbId))
                .orderBy(chunk -> chunk.id().asc())
                .selectColumn(chunk -> chunk.id())
                .toList();
        var array = new long[ids.size()];
        for (int i = 0; i < array.length; i++) {
            array[i] = ids.get(i);
        }
        return array;
    }

    /**
     * 分页读取知识库全部块向量（按id升序，仅取id与向量列）
     *
     * @param kbId 知识库id
     * @return 块向量行列表
     */
    private List<SysAiKbChunkVectorDTO> readAllVectors(Long kbId) {
        var result = new ArrayList<SysAiKbChunkVectorDTO>();
        var offset = 0;
        while (true) {
            var page = db.queryable(SysAiKbChunkEntity.class)
                    .where(chunk -> chunk.kbId().eq(kbId))
                    .orderBy(chunk -> chunk.id().asc())
                    .select(chunk -> Select.of(SysAiKbChunkVectorDTO.class, chunk.FETCHER.id().vector()))
                    .limit(offset, READ_PAGE_SIZE)
                    .toList();
            result.addAll(page);
            if (page.size() < READ_PAGE_SIZE) {
                return result;
            }
            offset += READ_PAGE_SIZE;
        }
    }

    /**
     * 创建构建用临时文件（优先使用配置的临时目录）
     *
     * @param kbId 知识库id
     * @return 临时文件路径
     * @throws IOException 临时文件创建失败
     */
    private Path createTempFile(Long kbId) throws IOException {
        var tmpDir = configService.getString(ConfigKey.AI_INDEX_TMP_DIR);
        if (StringUtils.isNotEmpty(tmpDir)) {
            var dir = Path.of(tmpDir);
            Files.createDirectories(dir);
            return Files.createTempFile(dir, "openloom-ai-index-" + kbId + "-", ".jvec");
        }
        return Files.createTempFile("openloom-ai-index-" + kbId + "-", ".jvec");
    }

    /**
     * 静默关闭快照句柄与临时副本（清理路径，失败仅记日志）
     *
     * @param index    快照索引，可为null
     * @param tempFile 临时副本路径，可为null
     */
    private static void closeQuietly(OnDiskGraphIndex index, Path tempFile) {
        if (index != null) {
            try {
                index.close();
            } catch (Throwable e) {
                log.warn("关闭索引快照读取句柄失败：{}", e.getMessage());
            }
        }
        if (tempFile != null) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (Throwable e) {
                log.warn("删除索引快照临时副本失败：{}", e.getMessage());
            }
        }
    }

    /**
     * 从缓存移除知识库索引句柄并标记退休（引用归零后由关闭线程释放 mmap，在途检索不受影响）
     *
     * @param kbId 知识库id
     */
    private void removeAndClose(Long kbId) {
        IndexHandle handle;
        synchronized (handles) {
            handle = handles.remove(kbId);
        }
        if (handle != null) {
            handle.retire();
        }
    }

    /**
     * 读取内存索引句柄上限配置
     *
     * @return 句柄上限
     */
    private int getMaxIndexes() {
        var maxIndexes = configService.getInteger(ConfigKey.AI_INDEX_MAX_INDEXES);
        return maxIndexes == null || maxIndexes < 1 ? DEFAULT_MAX_INDEXES : maxIndexes;
    }

    /**
     * 读取单库知识块数上限配置
     *
     * @return 块数上限
     */
    private int getMaxChunks() {
        var maxChunks = configService.getInteger(ConfigKey.AI_INDEX_MAX_CHUNKS);
        return maxChunks == null || maxChunks < 1 ? DEFAULT_MAX_CHUNKS : maxChunks;
    }

    /**
     * 内存索引句柄（指纹+快照索引+块id映射+临时副本）
     * 以引用计数协调检索与释放：检索前 tryAcquire 加引用、结束 release，退休后引用归零才真正关闭，
     * 保证 mmap 句柄不会在搜索线程遍历期间被释放
     */
    private static final class IndexHandle {
        /**
         * 句柄对应的数据指纹
         */
        private final String fingerprint;
        /**
         * 磁盘快照索引（mmap读取）
         */
        private final OnDiskGraphIndex index;
        /**
         * 块id映射（节点序号→知识块id，与快照同序）
         */
        private final long[] chunkIds;
        /**
         * 快照临时副本路径（readFile不可用时的回退副本，无则null）
         */
        private final Path tempFile;
        /**
         * 在途检索引用计数
         */
        private final AtomicInteger refs = new AtomicInteger(0);
        /**
         * 是否已关闭（保证关闭幂等）
         */
        private final AtomicBoolean closed = new AtomicBoolean(false);
        /**
         * 是否已标记退休（退休后不再接受新的引用）
         */
        private volatile boolean retiring;

        private IndexHandle(String fingerprint, OnDiskGraphIndex index, long[] chunkIds, Path tempFile) {
            this.fingerprint = fingerprint;
            this.index = index;
            this.chunkIds = chunkIds;
            this.tempFile = tempFile;
        }

        /**
         * 尝试加一次引用
         *
         * @return 已退休或已被关闭时返回false，调用方须按不可用处理
         */
        private boolean tryAcquire() {
            while (true) {
                if (retiring) {
                    return false;
                }
                int current = refs.get();
                if (refs.compareAndSet(current, current + 1)) {
                    //与退休标记竞争：标记发生在加引用之后时本次获取作废
                    if (retiring) {
                        release();
                        return false;
                    }
                    return true;
                }
            }
        }

        /**
         * 释放一次引用（引用归零且已退休时投递后台关闭）
         */
        private void release() {
            if (refs.decrementAndGet() <= 0 && retiring) {
                scheduleClose();
            }
        }

        /**
         * 标记退休：不再接受新引用，引用归零后由关闭线程释放资源
         */
        private void retire() {
            retiring = true;
            if (refs.get() <= 0) {
                scheduleClose();
            }
        }

        /**
         * 投递后台延迟关闭（异常不外泄到搜索主流程）
         */
        private void scheduleClose() {
            try {
                HandleCloser.EXECUTOR.schedule(this::closeIfIdle, HANDLE_CLOSE_DELAY_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable e) {
                log.warn("投递索引句柄关闭任务失败，改为就地关闭：{}", e.getMessage());
                closeIfIdle();
            }
        }

        /**
         * 引用归零才真正关闭（仍有在途检索时由其 release 时再次投递）
         */
        private void closeIfIdle() {
            if (refs.get() > 0) {
                return;
            }
            close();
        }

        /**
         * 关闭并释放资源（幂等，异常仅记日志）
         */
        private void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            try {
                index.close();
            } catch (Throwable e) {
                log.warn("关闭索引快照读取句柄失败：{}", e.getMessage());
            }
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Throwable e) {
                    log.warn("删除索引快照临时副本失败：{}", e.getMessage());
                }
            }
        }
    }
}
