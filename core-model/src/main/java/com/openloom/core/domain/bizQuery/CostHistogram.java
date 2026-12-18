package com.openloom.core.domain.bizQuery;

import com.openloom.common.utils.StringUtils;

/**
 * 耗时直方图（固定 12 段计数，用于聚合表的 P95 近似）。
 * <p>聚合表按 5 分钟桶落库，无法保留逐次耗时；用固定分段计数替代，汇总时合并多桶直方图再取 P95 分位所在段的上界。
 * 段上界为 5/10/20/50/100/200/500/1000/2000/5000/10000 毫秒，末段为无穷大（P95 落末段时用该组最大耗时兜底）。</p>
 */
public final class CostHistogram {
    /**
     * 各段上界（毫秒），末段（索引 = 长度）为无穷大
     */
    private static final long[] UPPER_BOUNDS_MS = {5L, 10L, 20L, 50L, 100L, 200L, 500L, 1_000L, 2_000L, 5_000L, 10_000L};

    /**
     * 段数量（含无穷大末段）
     */
    public static final int BUCKET_COUNT = UPPER_BOUNDS_MS.length + 1;

    /**
     * 各段计数
     */
    private final long[] counts;

    /**
     * 总计数
     */
    private long total;

    /**
     * 构造空直方图
     */
    public CostHistogram() {
        this.counts = new long[BUCKET_COUNT];
    }

    /**
     * 构造空直方图
     *
     * @return 空直方图
     */
    public static CostHistogram empty() {
        return new CostHistogram();
    }

    /**
     * 累加一次耗时
     *
     * @param costMs 耗时（毫秒，负数按 0 处理）
     */
    public void add(long costMs) {
        counts[bucketOf(Math.max(0L, costMs))]++;
        total++;
    }

    /**
     * 合并另一份直方图（逐段相加）
     *
     * @param other 待合并直方图，null 忽略
     */
    public void merge(CostHistogram other) {
        if (other == null) {
            return;
        }
        for (int i = 0; i < BUCKET_COUNT; i++) {
            counts[i] += other.counts[i];
        }
        total += other.total;
    }

    /**
     * 清零（刷盘取走增量后复位）
     */
    public void clear() {
        for (int i = 0; i < BUCKET_COUNT; i++) {
            counts[i] = 0L;
        }
        total = 0L;
    }

    /**
     * 复制一份（刷盘取快照用）
     *
     * @return 内容一致的新直方图
     */
    public CostHistogram copy() {
        var copy = new CostHistogram();
        copy.merge(this);
        return copy;
    }

    /**
     * 总计数
     *
     * @return 总计数
     */
    public long total() {
        return total;
    }

    /**
     * 指定段计数
     *
     * @param bucket 段索引
     * @return 该段计数；越界返回 0
     */
    public long countOf(int bucket) {
        return bucket < 0 || bucket >= BUCKET_COUNT ? 0L : counts[bucket];
    }

    /**
     * 计算 P95 耗时（累计到 ceil(total*95%) 位所在段，取该段上界）
     *
     * @param maxFallbackMs 该组最大耗时（落无穷大末段时兜底）
     * @return P95 耗时；无样本返回 0
     */
    public long p95(long maxFallbackMs) {
        if (total <= 0) {
            return 0L;
        }
        long target = (long) Math.ceil(total * 0.95d);
        long accumulated = 0L;
        for (int i = 0; i < BUCKET_COUNT; i++) {
            accumulated += counts[i];
            if (accumulated >= target) {
                return i < UPPER_BOUNDS_MS.length ? UPPER_BOUNDS_MS[i] : Math.max(maxFallbackMs, UPPER_BOUNDS_MS[BUCKET_COUNT - 2]);
            }
        }
        return Math.max(maxFallbackMs, 0L);
    }

    /**
     * 序列化为逗号分隔计数串（落库用）
     *
     * @return 形如 "0,1,2,..." 的 12 段计数
     */
    public String serialize() {
        var builder = new StringBuilder(BUCKET_COUNT * 4);
        for (int i = 0; i < BUCKET_COUNT; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(counts[i]);
        }
        return builder.toString();
    }

    /**
     * 反序列化（空串/段数不符/非数字一律降级为空直方图）
     *
     * @param text 逗号分隔计数串
     * @return 直方图，永远非 null
     */
    public static CostHistogram parse(String text) {
        var histogram = new CostHistogram();
        if (StringUtils.isEmpty(text)) {
            return histogram;
        }
        var parts = text.split(",");
        if (parts.length != BUCKET_COUNT) {
            return histogram;
        }
        try {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                long value = Long.parseLong(parts[i].trim());
                histogram.counts[i] = Math.max(0L, value);
                histogram.total += histogram.counts[i];
            }
        } catch (NumberFormatException e) {
            return new CostHistogram();
        }
        return histogram;
    }

    /**
     * 耗时归段
     *
     * @param costMs 耗时（毫秒）
     * @return 段索引
     */
    private static int bucketOf(long costMs) {
        for (int i = 0; i < UPPER_BOUNDS_MS.length; i++) {
            if (costMs <= UPPER_BOUNDS_MS[i]) {
                return i;
            }
        }
        return BUCKET_COUNT - 1;
    }
}
