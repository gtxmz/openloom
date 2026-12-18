package com.openloom.common.utils;

/**
 * 雪花 ID 位结构工具：与 {@link IdUtils#getId()} 的生成结构保持一致，供无容器的校验工具
 * （种子 ID 校验）与业务侧判断使用。
 *
 * <p>结构（高位到低位）：1 位符号位 + 45 位毫秒时间戳 + 9 位递增值高位 + 8 位机器 ID + 1 位递增值低位，
 * 即 {@code (ts << 18) | (seqHigh << 9) | (workerId << 1) | seqLow}。本类不依赖 Solon 容器，
 * 可在纯命令行环境加载；{@link IdUtils#isValidId(long)} 委托本类实现。</p>
 */
public final class IdFormat {
    /**
     * 递增值高位占用位数
     */
    public static final int SEQ_HIGH_BITS = 9;
    /**
     * 机器 ID 占用位数
     */
    public static final int WORKER_BITS = 8;
    /**
     * 递增值低位占用位数
     */
    public static final int SEQ_LOW_BITS = 1;
    /**
     * 递增值占用位数（高位+低位）
     */
    public static final int SEQ_BITS = SEQ_HIGH_BITS + SEQ_LOW_BITS;
    /**
     * 时间戳左移位数（递增值与机器 ID 合计占用的低位）
     */
    public static final int TIMESTAMP_SHIFT = SEQ_BITS + WORKER_BITS;
    /**
     * 机器 ID 最大值（依据其位数计算）
     */
    public static final int WORKER_MAX = ~(-1 << WORKER_BITS);
    /**
     * 时间戳合理下界：2015-01-01 00:00:00 UTC，早于此值的 ID 视为非本系统结构
     */
    public static final long MIN_TIMESTAMP = 1420070400000L;
    /**
     * 允许的未来时间偏移（防止把非法值误判为合法）：1 天
     */
    private static final long MAX_FUTURE_MS = 86_400_000L;
    /**
     * 单毫秒内递增值上限
     */
    private static final long SEQ_MAX = ~(-1L << SEQ_BITS);

    private IdFormat() {
    }

    /**
     * 判断字符串形式的 ID 是否符合本系统雪花结构
     *
     * @param value 待校验值（仅允许 1~19 位纯数字）
     * @return 合法返回 true；空、非数字、超出 long 范围或结构非法返回 false
     */
    public static boolean isValidId(String value) {
        if (value == null || value.isEmpty() || value.length() > 19) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        try {
            return isValidId(Long.parseLong(value));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 判断数值形式的 ID 是否符合本系统雪花结构：正数且时间戳段落在合理窗口内
     *
     * @param id 待校验值
     * @return 合法返回 true
     */
    public static boolean isValidId(long id) {
        if (id <= 0) {
            return false;
        }
        var timestamp = id >>> TIMESTAMP_SHIFT;
        return timestamp >= MIN_TIMESTAMP && timestamp <= System.currentTimeMillis() + MAX_FUTURE_MS;
    }

    /**
     * 解析 ID 中的毫秒时间戳段
     *
     * @param id ID
     * @return 生成时刻毫秒时间戳
     */
    public static long timestampOf(long id) {
        return id >>> TIMESTAMP_SHIFT;
    }

    /**
     * 按本系统雪花结构组装 ID（种子文件等无处调用生成器时的合规来源）
     *
     * @param timestamp 毫秒时间戳
     * @param sequence  毫秒内递增值，0~1023
     * @param workerId  机器 ID，0~255
     * @return 组装后的 ID
     */
    public static long compose(long timestamp, int sequence, int workerId) {
        if (sequence < 0 || sequence > SEQ_MAX) {
            throw new IllegalArgumentException("递增值必须在0~" + SEQ_MAX + "之间，当前为" + sequence);
        }
        if (workerId < 0 || workerId > WORKER_MAX) {
            throw new IllegalArgumentException("机器ID必须在0~" + WORKER_MAX + "之间，当前为" + workerId);
        }
        long seqHigh = ((long) sequence >> 1) & 0x1FFL;
        long seqLow = sequence & 1L;
        return (timestamp << TIMESTAMP_SHIFT)
                | (seqHigh << (WORKER_BITS + SEQ_LOW_BITS))
                | ((long) workerId << SEQ_LOW_BITS)
                | seqLow;
    }
}
