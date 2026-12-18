package com.openloom.common.utils;

import cn.hutool.core.thread.ThreadFactoryBuilder;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.util.NamedThreadFactory;
import org.slf4j.MDC;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

@XSlf4j
public class ThreadUtils {
    /**
     * 创建一个线程池，该线程池重用固定数量的线程，保持最小空闲线程数量为0
     */
    @Getter
    private static final ExecutorService threadPool;
    /**
     * 调度执行器（一般用于延时任务）
     */
    @Getter
    private static final ScheduledExecutorService scheduledExecutor;

    /**
     * 是否启用虚拟线程池
     */
    private static final boolean USE_VIRTUAL_THREAD;
    /**
     * 虚拟线程模式下的提交端并发闸门（null 表示传统线程池，由有界队列与拒绝策略限流）
     */
    private static final Semaphore VIRTUAL_GATE;
    /**
     * 虚拟线程模式下的排队队列：闸门已满时任务转入该有界队列，由调度线程在闸门出现空位时续投；
     * 提交线程（含请求线程）只做一次非阻塞 offer，绝不在闸门上等待
     */
    private static final BlockingQueue<Runnable> VIRTUAL_BACKLOG;
    /**
     * 排队队列容量（配置 open-loom.thread.backlog-capacity，默认 4096）
     */
    private static final int BACKLOG_CAPACITY;
    /**
     * 排队队列的续投线程（虚拟线程，阻塞在闸门上是可接受的：它不是请求线程）
     */
    private static volatile Thread backlogDispatcher;
    /**
     * 转入排队队列的任务累计数
     */
    @Getter
    private static final AtomicLong backloggedTaskCount = new AtomicLong();
    /**
     * 排队队列已满被丢弃的任务累计数
     */
    @Getter
    private static final AtomicLong backlogDropCount = new AtomicLong();
    /**
     * 线程池拒绝/闸门降级任务累计数（供监控告警排障）
     */
    @Getter
    private static final AtomicLong rejectedTaskCount = new AtomicLong();
    /**
     * 虚拟线程闸门已满时降级为调用线程执行的累计数（仅非请求线程走该降级）
     */
    @Getter
    private static final AtomicLong degradedTaskCount = new AtomicLong();
    /**
     * 上一次降级告警时间（毫秒），按间隔限流避免刷日志
     */
    private static volatile long lastDegradedWarnAt;

    static {
        int scheduledPoolSize = Runtime.getRuntime().availableProcessors() * 2;
        boolean useVirtualThread;
        try {
            useVirtualThread = Solon.cfg().getBool("solon.threads.virtual.enabled", true);//默认启用虚拟线程
        } catch (Throwable e) {
            //容错：配置读取失败（如Solon未初始化）时使用默认值，避免静态初始化异常
            log.warn("读取虚拟线程配置失败，默认使用虚拟线程：{}", e.getMessage());
            useVirtualThread = true;
        }
        USE_VIRTUAL_THREAD = useVirtualThread;
        if (useVirtualThread) {
            //虚拟线程执行器本身无界：提交端用有界闸门限制并发，闸门满时转入有界排队队列，
            //提交线程（含 Tomcat 请求线程）只做一次非阻塞尝试与入队，不再等待 5 秒
            VIRTUAL_GATE = new Semaphore(Math.max(1, cfgInt("open-loom.thread.virtual-max-concurrency", 1024)));
            BACKLOG_CAPACITY = Math.max(1, cfgInt("open-loom.thread.backlog-capacity", 4096));
            VIRTUAL_BACKLOG = new ArrayBlockingQueue<>(BACKLOG_CAPACITY);
            log.info("App: 使用虚拟线程池，并发闸门={}，排队容量={}", VIRTUAL_GATE.availablePermits(), BACKLOG_CAPACITY);
            threadPool = Executors.newVirtualThreadPerTaskExecutor();
            scheduledExecutor = new ScheduledThreadPoolExecutor(scheduledPoolSize, Thread.ofVirtual().name("Openloom-scheduledExecutor-").factory());
            backlogDispatcher = Thread.ofVirtual().name("Openloom-gate-dispatcher").start(ThreadUtils::dispatchLoop);
        } else {
            VIRTUAL_GATE = null;
            VIRTUAL_BACKLOG = null;
            BACKLOG_CAPACITY = 0;
            log.info("App: 使用传统线程池");
            // 核心线程数及最大线程数需要根据实际情况进行调整，并没有标准答案
            // 任务被提交到线程池首先是查看核心线程是否都在执行任务，如果没有则由空闲的核心线程执行任务
            // 如果都在执行任务则查看任务队列是否已满，没满则提交到任务队列，核心线程会在完成自己的任务后执行队列中的任务
            // 如果任务队列已满，则查看线程池是否到了最大线程数，如果没到，则创建一个新的线程去执行，如果满了，则触发拒绝策略
            // 线程池核心线程数默认设定为逻辑处理器数量*4，若是CPU密集型任务居多，则此值可以往下调，若IO密集型居多则也可适量调高
            int corePoolSize = Runtime.getRuntime().availableProcessors() * 4;//默认的核心线程数为CPU核心*4
            int maxPoolSize = corePoolSize * 3;//默认的最大线程数为核心线程数*3
            //如果配置文件中设置了核心线程数，则使用配置文件中的值
            int configuredCore = cfgInt("open-loom.thread.corePoolSize", -1);
            if (configuredCore > 0) {
                corePoolSize = configuredCore;
            }
            //如果配置文件中设置了最大线程数，则使用配置文件中的值
            int configuredMax = cfgInt("open-loom.thread.maxPoolSize", -1);
            if (configuredMax > 0) {
                maxPoolSize = configuredMax;
            }
            threadPool = new ThreadPoolExecutor(
                    corePoolSize, //核心线程数
                    maxPoolSize, //最大线程数
                    60, //空闲线程存活时间(秒)。一个线程如果处于空闲状态，且当前的线程数量大于corePoolSize,那么在指定时间后，这个空闲线程就会被销毁
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(Math.max(1024, corePoolSize * 8)),//有界队列：容量过小会在突发时立刻拒绝
                    ThreadFactoryBuilder.create().setNamePrefix("openloomPool_").build(),
                    new ThreadPoolExecutor.CallerRunsPolicy() {//拒绝策略：队列满由调用线程执行（降级不丢任务），并累计拒绝计数
                        @Override
                        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
                            rejectedTaskCount.incrementAndGet();
                            String msg = String.format("任务[%1$s]提交失败，线程池已满，降级为调用线程执行，当前运行线程总数[%2$s]，活动线程数[%3$s]，等待运行任务数[%4$s]",
                                    r, e.getPoolSize(), e.getActiveCount(), e.getQueue().size());
                            log.warn("==> {}", msg);
                            super.rejectedExecution(r, e);
                        }
                    }
            );
            scheduledExecutor = new ScheduledThreadPoolExecutor(scheduledPoolSize, new NamedThreadFactory("Openloom-scheduledExecutor-"));
        }
    }

    /**
     * 读取整型配置：Solon 未初始化或配置非法时回落默认值
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 配置值
     */
    private static int cfgInt(String key, int defaultValue) {
        try {
            return Solon.cfg().getInt(key, defaultValue);
        } catch (Throwable e) {
            log.warn("读取配置[{}]失败，使用默认值{}：{}", key, defaultValue, e.getMessage());
            return defaultValue;
        }
    }

    /**
     * 归还虚拟线程并发闸门许可
     */
    private static void releaseGate() {
        if (VIRTUAL_GATE != null) {
            VIRTUAL_GATE.release();
        }
    }

    /**
     * 虚拟线程模式提交：闸门有空位立即执行，否则转入有界排队队列；全程不阻塞提交线程
     *
     * @param wrapped 已包装的任务（异常计数/失败回调/MDC 已就绪）
     * @return true=已受理（直接提交或入队）；false=闸门与排队队列均满，由调用方降级或丢弃
     */
    private static boolean submitOrQueue(@NonNull Runnable wrapped) {
        if (VIRTUAL_GATE.tryAcquire()) {
            submitGated(wrapped);
            return true;
        }
        if (Thread.currentThread() == backlogDispatcher) {
            //续投线程自身不应再入队（会造成自等待），直接执行
            wrapped.run();
            return true;
        }
        if (VIRTUAL_BACKLOG.offer(wrapped)) {
            backloggedTaskCount.incrementAndGet();
            return true;
        }
        return false;
    }

    /**
     * 持有闸门许可后提交到虚拟线程池，任务结束（含异常）归还许可
     *
     * @param wrapped 已包装的任务
     */
    private static void submitGated(@NonNull Runnable wrapped) {
        try {
            threadPool.submit(() -> {
                try {
                    wrapped.run();
                } finally {
                    releaseGate();
                }
            });
        } catch (RejectedExecutionException e) {
            //虚拟线程池理论上不拒绝；真出现则归还许可并计数告警，不把异常抛回业务线程
            releaseGate();
            rejectedTaskCount.incrementAndGet();
            log.error("虚拟线程任务提交被拒绝，任务已丢弃", e);
        }
    }

    /**
     * 排队队列的续投循环：后台线程按闸门空位逐个续投（这里允许阻塞等待许可，因为它不是请求线程）
     */
    private static void dispatchLoop() {
        while (true) {
            try {
                var wrapped = VIRTUAL_BACKLOG.take();
                VIRTUAL_GATE.acquire();
                submitGated(wrapped);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable e) {
                log.error("虚拟线程排队任务续投失败", e);
            }
        }
    }

    /**
     * 闸门与排队队列均满时的最后处理：非请求线程降级为调用线程执行（避免任务丢失），
     * 请求线程不再占用业务线程而是快速丢弃并计数告警，防止日志/导出风暴把接口延迟一起拖垮
     *
     * @param task 原始任务（降级直执时需要）
     * @return true=已降级执行；false=请求线程侧已丢弃
     */
    private static boolean degradeOrDrop(@NonNull Runnable task) {
        if (Context.current() != null) {
            long total = backlogDropCount.incrementAndGet();
            rejectedTaskCount.incrementAndGet();
            log.error("虚拟线程闸门与排队队列均已满，请求线程侧快速丢弃任务，累计丢弃[{}]（队列深度={}）", total, backlogDepth());
            return false;
        }
        degradedTaskCount.incrementAndGet();
        warnDegraded();
        return true;
    }

    /**
     * 降级告警（按间隔限流）：降级曾经完全不可见，这里保证监控与日志能看到
     */
    private static void warnDegraded() {

        var now = System.currentTimeMillis();
        if (now - lastDegradedWarnAt < 5000L) {
            return;
        }
        lastDegradedWarnAt = now;
        log.warn("虚拟线程闸门已满，任务降级为调用线程执行，累计降级[{}]，排队深度={}",
                degradedTaskCount.get(), backlogDepth());
    }

    /**
     * @return 当前排队深度（传统线程池模式恒为 0）
     */
    public static int backlogDepth() {
        return VIRTUAL_BACKLOG == null ? 0 : VIRTUAL_BACKLOG.size();
    }

    /**
     * 执行任务包装：透传 TRACE_ID、异常计数与失败回调
     *
     * @param task      任务
     * @param onFailure 失败回调（可为 null）
     * @param traceId   链路标识
     */
    private static void runTask(Runnable task, @Nullable Consumer<Throwable> onFailure, @Nullable String traceId) {
        try {
            if (StringUtils.isNotEmpty(traceId)) {
                MDC.put("TRACE_ID", traceId);
            }
            task.run();
        } catch (Exception e) {
            failedTaskCount.incrementAndGet();
            log.error("无返回值任务执行异常", e);
            if (onFailure != null) {
                try {
                    onFailure.accept(e);
                } catch (Throwable cbErr) {
                    log.warn("异步任务失败回调执行异常", cbErr);
                }
            }
        } finally {
            //线程复用，清除本包装放入的TRACE_ID，避免MDC串流污染
            if (StringUtils.isNotEmpty(traceId)) {
                MDC.remove("TRACE_ID");
            }
        }
    }

    /**
     * 无返回值异步任务的失败计数（进程内累计，供监控告警与排障使用）
     */
    @Getter
    private static final AtomicLong failedTaskCount = new AtomicLong();

    /**
     * 向线程池提交任务，无返回值直接执行
     *
     * @param task 需要运行的任务
     */
    @NonNull
    public static Future<?> run(@NonNull Runnable task) {
        return run(task, null);
    }

    /**
     * 向线程池提交任务，无返回值直接执行；任务异常计入失败计数并可回调通知调用方
     *
     * @param task      需要运行的任务
     * @param onFailure 任务异常时的回调（可为null；回调自身异常仅记录日志）
     */
    @NonNull
    public static Future<?> run(@NonNull Runnable task, @Nullable Consumer<Throwable> onFailure) {
        var traceId = MDC.get("TRACE_ID");
        Runnable wrapped = () -> runTask(task, onFailure, traceId);
        if (!USE_VIRTUAL_THREAD || VIRTUAL_GATE == null) {
            return threadPool.submit(wrapped);
        }
        if (!submitOrQueue(wrapped)) {
            //闸门与排队队列都满：请求线程不执行重任务，非请求线程降级直执，避免任务悬空
            if (degradeOrDrop(task)) {
                runTask(task, onFailure, traceId);
            }
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 延迟执行任务
     *
     * @param task  任务
     * @param delay 延后的时间（毫秒）
     */
    @NonNull
    public static ScheduledFuture<?> runDelay(@NonNull Runnable task, long delay) {
        var traceId = MDC.get("TRACE_ID");
        return scheduledExecutor.schedule(() -> {
            try {
                if (StringUtils.isNotEmpty(traceId)) {
                    MDC.put("TRACE_ID", traceId);
                }
                task.run();
            } catch (Exception e) {
                log.error("延时任务执行异常", e);
            } finally {
                //线程复用，清除本包装放入的TRACE_ID，避免MDC串流污染
                if (StringUtils.isNotEmpty(traceId)) {
                    MDC.remove("TRACE_ID");
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    /**
     * 延迟delay毫秒执行并以此为间隔重复执行
     *
     * @param task  任务
     * @param delay 延后的时间（毫秒）
     */
    @NonNull
    public static ScheduledFuture<?> runDelayAndRepeat(@NonNull Runnable task, long delay) {
        var traceId = MDC.get("TRACE_ID");
        return scheduledExecutor.scheduleWithFixedDelay(() -> {
            try {
                if (StringUtils.isNotEmpty(traceId)) {
                    MDC.put("TRACE_ID", traceId);
                }
                task.run();
            } catch (Exception e) {
                log.error("延时并重复执行任务执行异常", e);
            } finally {
                //线程复用，每轮执行后清除本包装放入的TRACE_ID，避免MDC串流污染
                if (StringUtils.isNotEmpty(traceId)) {
                    MDC.remove("TRACE_ID");
                }
            }
        }, delay, delay, TimeUnit.MILLISECONDS);
    }

    /**
     * 有返回值执行
     * 主线程中使用Future.get()获取返回值时，会阻塞主线程，直到任务执行完毕
     *
     * @param task 需要运行的任务
     */
    @NonNull
    public static <T> Future<T> run(@NonNull Callable<T> task) {
        var traceId = MDC.get("TRACE_ID");
        if (!USE_VIRTUAL_THREAD || VIRTUAL_GATE == null) {
            return threadPool.submit(() -> callTask(task, traceId));
        }
        var result = new CompletableFuture<T>();
        Runnable wrapped = () -> {
            try {
                result.complete(callTask(task, traceId));
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        };
        if (!submitOrQueue(wrapped)) {
            if (Context.current() != null) {
                //请求线程侧快速失败：返回明确的繁忙异常，不让业务线程替排队任务执行
                degradeOrDrop(wrapped);
                result.completeExceptionally(new RejectedExecutionException("系统繁忙，任务被拒绝（排队队列已满）"));
            } else {
                //非请求线程降级直执，结果写回同一个 Future
                degradedTaskCount.incrementAndGet();
                warnDegraded();
                wrapped.run();
            }
        }
        return result;
    }

    /**
     * 有返回值任务包装：透传 TRACE_ID，异常记录后原样抛出
     *
     * @param task    任务
     * @param traceId 链路标识
     * @param <T>     返回值类型
     * @return 任务结果
     * @throws Exception 任务异常
     */
    private static <T> T callTask(@NonNull Callable<T> task, @Nullable String traceId) throws Exception {
        try {
            if (StringUtils.isNotEmpty(traceId)) {
                MDC.put("TRACE_ID", traceId);
            }
            return task.call();
        } catch (Exception e) {
            log.error("有返回值任务执行异常", e);
            throw e;
        } finally {
            //线程复用，清除本包装放入的TRACE_ID，避免MDC串流污染
            if (StringUtils.isNotEmpty(traceId)) {
                MDC.remove("TRACE_ID");
            }
        }
    }

    /**
     * 批量执行任务并等待结果
     *
     * @param tasks 任务列表
     */
    @NonNull
    public static <T> List<Future<T>> run(@NonNull Collection<? extends Callable<T>> tasks) {
        try {
            return threadPool.invokeAll(tasks);
        } catch (InterruptedException e) {
            log.error("==> 批量执行任务并等待结果失败", e);
            throw new RuntimeException(e);
        }
    }

    /**
     * 批量执行任务并等待结果
     *
     * @param tasks   任务列表
     * @param timeout 等待时间
     * @param unit    时间单位
     */
    @NonNull
    public static <T> List<Future<T>> run(@NonNull Collection<? extends Callable<T>> tasks, long timeout, @NonNull TimeUnit unit) {
        try {
            return threadPool.invokeAll(tasks, timeout, unit);
        } catch (InterruptedException e) {
            log.error("==> 批量执行任务并等待结果失败", e);
            throw new RuntimeException(e);
        }
    }
}
