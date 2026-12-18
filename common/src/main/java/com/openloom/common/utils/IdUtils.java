package com.openloom.common.utils;

import cn.hutool.core.util.IdUtil;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.Solon;

import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 算法参考了<a href="https://github.com/simonalong/Butterfly">Butterfly</a>的设计，无时钟回拨问题<br/>
 * 本雪花ID的结构，从左到右<br/>
 * 1-符号位<br/>
 * 2-46 毫秒级时间戳，45位，可用到3085年<br/>
 * 47-55 递增值的高9位，共10位，每毫秒最多生成1024个，换算为每秒102.4万个，短时间不够的话还能消耗timestamp与当前系统时间戳的差值<br/>
 * 56-63 机器ID，8位，可用到256台<br/>
 * 64- 递增值的低位，与高9位组合成10位，拆开的目的是为了解决ID总是偶数或者奇数的问题<br/>
 * 雪花ID生成性能测试（i7-11700，64G(4*16) DDR4 3200MHz）：<br/>
 * 单线程：7000万/秒<br/>
 * 8线程：4100万/秒<br/>
 * 为什么不用AtomicReference/VarHandle CAS操作？<br/>
 * 实测改CAS后单线程生成能力有提升，但在多线程（8线程并发）下性能急剧下降，本质是无锁CAS在极高竞争下的空转开销+大量临时对象的GC压力超过了锁的上下文切换开销<br/>
 * 需要分段CAS来提升性能，分段又需要占用起码3位的id（8段），况且有锁版本的性能也足以满足需要
 */
@XSlf4j
public class IdUtils {
    /**
     * 机器ID，0~255
     */
    private static volatile Long workerId = null;
    /**
     * 以启动时的时间戳为起始点，后续递增值满了就会将时间戳增加1，同时重置递增值为0
     */
    private static long timestamp = System.currentTimeMillis();
    /**
     * 递增值，每次获取id时递增，到最大值时回到0，这个最大值是 2^10-1，4095
     */
    private static long sequence = 0L;
    /**
     * 机器ID占用的位数
     */
    private static final int WORKER_BITS = 8;
    /**
     * 递增值占用的位数（低位），递增值被拆成2部分用于解决ID一直是奇数或偶数的问题
     */
    private static final int SEQ_LOW_BITS = 1;
    /**
     * 递增值占用的位数（高位），递增值被拆成2部分用于解决ID一直是奇数或偶数的问题
     */
    private static final int SEQ_HIGH_BITS = 9;
    /**
     * 递增值占用的位数，高位+低位
     */
    private static final int SEQ_BITS = SEQ_HIGH_BITS + SEQ_LOW_BITS;
    /**
     * 递增值低位的掩码
     */
    private static final long SEQ_LOW_MARK = ~(-1L << SEQ_LOW_BITS);
    /**
     * 递增值高位的掩码
     */
    private static final long SEQ_HIGH_MARK = ~(-1L << (SEQ_HIGH_BITS)) << (WORKER_BITS + SEQ_LOW_BITS);
    /**
     * 机器ID的掩码
     */
    private static final long WORKER_MARK = (~(-1L << WORKER_BITS)) << SEQ_LOW_BITS;
    /**
     * 递增值的最大值（依据其位数计算）
     */
    private static final long SEQ_MAX = ~(-1 << SEQ_BITS);
    /**
     * 机器ID的最大值（依据其位数计算）
     */
    private static final int WORKER_MAX = ~(-1 << WORKER_BITS);
    /**
     * 锁
     */
    private static final ReentrantLock lock = new ReentrantLock();

    /**
     * 机器ID缓存的有效时间（分钟），应大于1分钟
     */
    public static final int WORKER_ID_CACHE_MINUTE = 11;
    private static boolean stopped = false;
    /**
     * 机器ID不可用的原因（集群模式下续期失主或续期异常时置位）：发号直接失败，避免用旧workerId生成重复ID
     */
    private static volatile String workerIdError = null;

    // 内置固定128位XTEA密钥
    private static final int[] KEY = {0x6F2A7C1E, 0xB5D89340, 0x1E9C4F7A, 0x83D6B209};

    /**
     * 获取雪花ID
     *
     * @return ID
     */
    @NonNull
    public static Long getId() {
        AssertUtils.isFalse(stopped, "应用停止，ID生成器已停止生成ID");
        AssertUtils.notNull(workerId, workerIdError == null ? "机器ID暂未完成设置" : workerIdError);
        long ts, seq, wid;
        try {
            lock.lock();
            //如果时间戳比当前时间慢超过1小时，则重置时间戳为当前时间-1小时
            var t = System.currentTimeMillis() - 3600 * 1000;
            if (timestamp < t) {
                timestamp = t;
            }
            //递增值达到最大值时变为0同时时间戳递增1
            if (sequence >= SEQ_MAX) {
                sequence = 0L;
                timestamp++;
            } else {
                sequence++;
            }
            // 在锁内捕获值到局部变量，避免释放锁后被其他线程覆盖导致重复ID
            ts = timestamp;
            seq = sequence;
            wid = workerId;
        } finally {
            lock.unlock();
        }
        return (ts << (SEQ_BITS + WORKER_BITS))
                | (seq << WORKER_BITS & SEQ_HIGH_MARK)
                | (wid << SEQ_LOW_BITS & WORKER_MARK)
                | (seq & SEQ_LOW_MARK);
    }

    /**
     * 获取UUID（带横线）
     *
     * @return UUID（带横线）
     */
    @NonNull
    public static String getUUID() {
        return IdUtil.randomUUID();
    }

    /**
     * 获取UUID（不带横线）
     *
     * @return UUID（不带横线）
     */
    @NonNull
    public static String getSimpleUUID() {
        return IdUtil.simpleUUID();
    }

    public static void stop() {
        stopped = true;
    }

    /**
     * 设置机器ID（集群模式由 {@code IdWorkerInitializer} 从缓存中分配，单机模式由静态初始化赋值）
     *
     * @param id 机器ID
     */
    public static void setWorkerId(int id) {
        if (id > WORKER_MAX) {
            throw new IllegalArgumentException("workerId不能超过" + WORKER_MAX);
        }
        if (id < 0) {
            throw new IllegalArgumentException("workerId不能小于0");
        }
        log.info("设置ID生成器中的机器ID为：{}", id);
        workerIdError = null;
        workerId = (long) id;
    }

    /**
     * 停止发号：机器ID失主（缓存键被其他节点占用/丢失）或续期异常时调用，
     * 之后 getId() 直接抛出带原因的异常，宁可调用方失败也不生成可能重复的ID
     *
     * @param reason 不可用原因（会作为异常信息返回给调用方）
     */
    public static void markWorkerIdUnavailable(String reason) {
        workerIdError = StringUtils.isEmpty(reason) ? "机器ID不可用，已停止生成ID" : reason;
        workerId = null;
        log.error("停止生成ID：{}", workerIdError);
    }

    /**
     * 判断当前是否具备发号能力（机器ID已分配且未被标记不可用），供健康检查/告警使用
     *
     * @return 可发号返回 true
     */
    public static boolean isWorkerIdAvailable() {
        return workerId != null;
    }

    public static int getWorkerId() {
        var wid = workerId;
        AssertUtils.notNull(wid, workerIdError == null ? "机器ID暂未完成设置" : workerIdError);
        return wid.intValue();
    }

    /**
     * 根据ID反推机器ID
     *
     * @param id ID
     * @return 机器ID
     */
    public static long getWorkerIdById(long id) {
        return (id & WORKER_MARK) >> SEQ_LOW_BITS;
    }

    /**
     * 判断 ID 是否符合本系统雪花结构（委托 {@link IdFormat}，供种子文件等外部写入值校验）
     *
     * @param id ID
     * @return 是本系统结构返回 true
     */
    public static boolean isValidId(long id) {
        return IdFormat.isValidId(id);
    }

    /**
     * 判断字符串形式的 ID 是否符合本系统雪花结构（委托 {@link IdFormat}）
     *
     * @param id 字符串 ID
     * @return 是本系统结构返回 true
     */
    public static boolean isValidId(String id) {
        return IdFormat.isValidId(id);
    }

    /**
     * 设置XTEA密钥，用于long转UUID及反向解析时的密钥
     *
     * @param key XTEA密钥
     */
    public static void setXetaKey(int[] key) {
        AssertUtils.notNull(key, "XTEA密钥不能为空");
        AssertUtils.isTrue(key.length == 4, "XTEA密钥必须是4个int数组");
        KEY[0] = key[0];
        KEY[1] = key[1];
        KEY[2] = key[2];
        KEY[3] = key[3];
    }

    /**
     * 根据ID获取UUID（可反向解析）
     *
     * @param id ID（Long）
     * @return UUID（带下划线）
     */
    public static String getUUIDByLongId(long id) {
        // XTEA 加密
        int v0 = (int) (id >>> 32);
        int v1 = (int) id;
        int sum = 0;
        for (int i = 0; i < 32; i++) {
            sum += 0x9E3779B9;
            v0 += ((v1 << 4) ^ (v1 >>> 5)) + v1 ^ sum + KEY[sum & 3];
            v1 += ((v0 << 4) ^ (v0 >>> 5)) + v0 ^ sum + KEY[(sum >>> 11) & 3];
        }
        long cipher = ((long) v0 << 32) | (v1 & 0xFFFFFFFFL);

        // 拆分密文嵌入UUID位结构
        long high60 = cipher >>> 4;
        long low4 = cipher & 0xFL;
        long mostSig = (high60 >>> 12) << 16 | (0x4L << 12) | (high60 & 0xFFFL);

        // 确定性填充，保证UUID外观无规律
        long x = cipher ^ KEY[0];
        x += 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        long pad = (x ^ (x >>> 31)) & 0x3FFFFFFFFFFFFFFL;

        long leastSig = (1L << 63) | (low4 << 58) | pad;
        return new UUID(mostSig, leastSig).toString();
    }

    /**
     * 根据UUID获取ID
     *
     * @param uuidStr UUID（带下划线）
     * @return ID（Long）
     */
    @SuppressWarnings("NumericOverflow")
    public static long getLongIdByUUID(String uuidStr) {
        var uuid = UUID.fromString(uuidStr);
        long mostSig = uuid.getMostSignificantBits();
        long leastSig = uuid.getLeastSignificantBits();

        // 从UUID中提取完整64位密文
        long high60 = (mostSig >>> 16) << 12 | (mostSig & 0xFFFL);
        long low4 = (leastSig >>> 58) & 0xFL;
        long cipher = (high60 << 4) | low4;

        // XTEA 解密还原
        int v0 = (int) (cipher >>> 32);
        int v1 = (int) cipher;
        int sum = 0x9E3779B9 * 32;
        for (int i = 0; i < 32; i++) {
            v1 -= ((v0 << 4) ^ (v0 >>> 5)) + v0 ^ sum + KEY[(sum >>> 11) & 3];
            v0 -= ((v1 << 4) ^ (v1 >>> 5)) + v1 ^ sum + KEY[sum & 3];
            sum -= 0x9E3779B9;
        }
        return ((long) v0 << 32) | (v1 & 0xFFFFFFFFL);
    }

    static {
        //无容器上下文（纯单元测试直接加载本类）时 cfg 为 null，按单机默认值初始化，避免静态块 NPE
        var cfg = Solon.cfg();
        if (cfg == null || !cfg.getBool(ConfigKey.CLUSTER_ENABLED, false)) {
            //单机模式：使用配置的机器位起始值（未配置时保持历史行为 1），正式区可配置 128 与测试区分段
            workerId = (long) cfgWorkerBound(ConfigKey.ID_WORKER_MIN, 1, "起始值");
        }
        //集群模式：workerId 由 IdWorkerInitializer 在服务启动时从缓存分配后注入
    }

    /**
     * 读取机器位段配置并校验范围
     *
     * @param key          配置键
     * @param defaultValue 未配置时的默认值
     * @param label        配置含义（异常信息使用）
     * @return 机器位边界值
     */
    private static int cfgWorkerBound(String key, int defaultValue, String label) {
        //无容器上下文时无法读取配置，直接使用默认值
        var cfg = Solon.cfg();
        int value = cfg == null ? defaultValue : cfg.getInt(key, defaultValue);
        if (value < 0 || value > WORKER_MAX) {
            throw new RuntimeException("机器ID" + label + "[" + key + "]必须在0~" + WORKER_MAX + "之间，当前为" + value);
        }
        return value;
    }
}
