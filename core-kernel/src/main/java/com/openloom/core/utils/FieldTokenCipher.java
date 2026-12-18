package com.openloom.core.utils;

import com.openloom.common.utils.AssertUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务数据模型加密字段的字符级 token 密文算法（自研，替代 easy-query 分段滑窗 AES 方案）。
 *
 * <p><b>密文格式</b>：每个 Unicode 码点编码为 5 字符 token（base36 全小写 {@code 0-9a-z}），
 * token 间以 {@code -} 分隔，形如 {@code t1-t2-...-tn}，密文长度恒为 {@code 6n-1}（空串加密为空串）。
 * token 内不含分隔符，故 {@code -} 仅出现在 ≡5 (mod 6) 位置：任何密文子串匹配必然对齐 token 边界，
 * "密文包含子串 ⟺ 明文包含对应子串"结构性成立——任意长度（含单字符、单 emoji）的包含搜索均精确命中、无漏检。</p>
 *
 * <p><b>token 生成</b>：keyed FPE（12 轮 Feistel，轮函数 HMAC-SHA256，域 [0, 2^21) 覆盖全部 Unicode 码点、
 * 含代理段容错），token 值 {@code y = z×28 + chk(z)}（{@code z} 为置换结果，{@code chk} 为无密钥混合哈希校验位；
 * 28 为 5 字符 base36 空间（36^5）能容纳 2^21 域的最大校验位基数）。解密四层校验：
 * 结构（5 字符分组 / 分隔符位置 / 长度 ≡5 mod 6）→ 字符集 {@code [0-9a-z]} → 值域 + 校验位 →
 * 逆映射码点 ≤ 0x10FFFF。存量明文与非法 token 由校验拦截，不静默误解为乱码。</p>
 *
 * <p><b>确定性</b>：同一密钥下同明文恒同密文（置换 + 固定校验位），等值/包含/IN 搜索均可先加密再比较。</p>
 *
 * <p><b>缓存</b>：码点 ↔ token 值双向进程内缓存（各上限 2^17 条，超出停写）；未命中约 12 次 HMAC（微秒级），
 * 常用字符集稳态命中率近 100%。</p>
 *
 * <p><b>兼容性</b>：与旧 base64 密文（长度 ≡0 mod 6，与本格式 ≡5 mod 6 严格不相交）及存量明文均不兼容，
 * 解密时由校验拒绝并报"请人工处理"（平台口径：不做历史数据搬迁/双读）。密钥/IV 读取配置项
 * {@code open-loom.colum-encrypt.key} / {@code open-loom.colum-encrypt.iv}，不可更换。</p>
 */
@XSlf4j
public class FieldTokenCipher {

    /** 密钥配置项 key */
    private static final String CONFIG_KEY = "open-loom.colum-encrypt.key";
    /** 初始化向量配置项 key */
    private static final String CONFIG_IV = "open-loom.colum-encrypt.iv";
    /** 密钥派生标签（防跨用途密钥复用） */
    private static final String KDF_LABEL = "open-loom-field-token-cipher-v1";

    /** FPE 域位数：2^21 覆盖全部 Unicode 码点（0x10FFFF < 2^21） */
    private static final int FPE_BITS = 21;
    /** FPE 域大小 */
    private static final int FPE_SIZE = 1 << FPE_BITS;
    /** 最大合法码点（Unicode 上限） */
    private static final int MAX_CODEPOINT = Character.MAX_CODE_POINT;
    /** Feistel 轮数 */
    private static final int FEISTEL_ROUNDS = 12;
    /** 低半区位数 */
    private static final int LO_BITS = FPE_BITS / 2;
    /** 低半区掩码（10 位） */
    private static final int LO_MASK = (1 << LO_BITS) - 1;
    /** 高半区掩码（11 位） */
    private static final int HI_MASK = (1 << (FPE_BITS - LO_BITS)) - 1;

    /** 校验位基数：36^5 空间能容纳 2^21 域的最大值（2^21 × 28 + 27 < 36^5） */
    private static final int CHECK_RADIX = 28;
    /** token 字符数 */
    private static final int TOKEN_LENGTH = 5;
    /** 码点/token 值每个 6 字符块的长度（5 token 字符 + 1 分隔符） */
    private static final int BLOCK_LENGTH = TOKEN_LENGTH + 1;
    /** base36 字母表（全小写：规避 CI collation 大小写折叠与 LIKE 通配符/转义符） */
    private static final char[] ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz".toCharArray();
    /** token 间的分隔符（刚性网格锚点，不可省） */
    private static final char SEPARATOR = '-';

    /** 单方向缓存条目上限（超出停写，防大字符集把堆撑大） */
    private static final int CACHE_LIMIT = 1 << 17;

    /** 单例（懒加载读取配置，DCL） */
    private static volatile FieldTokenCipher instance;

    /** HMAC 派生密钥（SHA-256(label|key|iv)） */
    private final ThreadLocal<Mac> threadMac;
    /** 码点 → token 值缓存 */
    private final ConcurrentHashMap<Integer, Integer> encodeCache = new ConcurrentHashMap<>();
    /** token 值 → 码点缓存（仅存完整校验通过的映射） */
    private final ConcurrentHashMap<Integer, Integer> decodeCache = new ConcurrentHashMap<>();

    /**
     * 构造密码器（生产默认走 {@link #getInstance()} 单例读配置；显式密钥构造供列加密策略与独立使用/测试注入）
     *
     * @param key 密钥（缺失 fail-fast，防止静默落非预期数据）
     * @param iv  初始化向量（缺失 fail-fast）
     * @throws com.openloom.common.exception.ArgumentException 密钥或向量未配置时抛出
     */
    public FieldTokenCipher(String key, String iv) {
        AssertUtils.notNull(key, "加密存储密钥未配置：请设置 open-loom.colum-encrypt.key");
        AssertUtils.notNull(iv, "加密存储初始化向量未配置：请设置 open-loom.colum-encrypt.iv");
        var hmacKey = deriveKey(key, iv);
        this.threadMac = ThreadLocal.withInitial(() -> createMac(hmacKey));
    }

    /**
     * 获取单例（懒加载读取配置；密钥/IV 缺失时 fail-fast，不缓存失败态以便配置补齐后重试）
     *
     * @return 密码器单例
     */
    public static FieldTokenCipher getInstance() {
        var local = instance;
        if (local == null) {
            synchronized (FieldTokenCipher.class) {
                local = instance;
                if (local == null) {
                    local = new FieldTokenCipher(readConfig(CONFIG_KEY), readConfig(CONFIG_IV));
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * 加密字符串：逐码点编码为 5 字符 token 并以 {@code -} 连接
     *
     * @param plaintext 明文（null 返回 null；空串加密为空串）
     * @return 密文（长度 = 6 × 码点数 - 1）
     */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        var codePointCount = plaintext.codePointCount(0, plaintext.length());
        if (codePointCount == 0) {
            return "";
        }
        var sb = new StringBuilder(BLOCK_LENGTH * codePointCount - 1);
        for (var i = 0; i < plaintext.length(); ) {
            var codePoint = plaintext.codePointAt(i);
            if (sb.length() > 0) {
                sb.append(SEPARATOR);
            }
            sb.append(encodeToken(tokenValue(codePoint)));
            i += Character.charCount(codePoint);
        }
        return sb.toString();
    }

    /**
     * 解密字符串：结构 + 字符集 + 值域/校验位 + 逆映射域 四层校验后逐 token 还原码点
     *
     * @param ciphertext 密文（null 返回 null；空串解密为空串）
     * @return 明文
     * @throws IllegalArgumentException 任一 token 不符格式或校验失败（存量明文/旧密文/遭篡改）时抛出
     */
    public String decrypt(String ciphertext) {
        if (ciphertext == null) {
            return null;
        }
        var length = ciphertext.length();
        if (length == 0) {
            return "";
        }
        if (length % BLOCK_LENGTH != TOKEN_LENGTH) {
            throw new IllegalArgumentException("非法密文：长度 " + length + " 不符合 token 格式");
        }
        var tokenCount = (length + 1) / BLOCK_LENGTH;
        var sb = new StringBuilder(tokenCount);
        for (var t = 0; t < tokenCount; t++) {
            var offset = t * BLOCK_LENGTH;
            if (t > 0 && ciphertext.charAt(offset - 1) != SEPARATOR) {
                throw new IllegalArgumentException("非法密文：token 分隔符缺失");
            }
            sb.appendCodePoint(codePointOfToken(ciphertext, offset));
        }
        return sb.toString();
    }

    /**
     * 码点 → token 值（缓存 + FPE 置换 + 校验位；域 [0, 2^21) 内置换恒有输出）
     *
     * @param codePoint 码点
     * @return token 值 y = z×28 + chk(z)
     */
    private int tokenValue(int codePoint) {
        var cached = encodeCache.get(codePoint);
        if (cached != null) {
            return cached;
        }
        var z = feistel(codePoint, false);
        var value = z * CHECK_RADIX + checkDigit(z);
        if (encodeCache.size() < CACHE_LIMIT) {
            encodeCache.put(codePoint, value);
        }
        return value;
    }

    /**
     * 密文块（5 字符 token）→ 码点（值域 + 校验位 + 逆映射域校验；仅完整通过的映射进缓存）
     *
     * @param text 密文
     * @param offset token 起始下标
     * @return 码点
     * @throws IllegalArgumentException 字符集/值域/校验位/逆映射域任一不符时抛出
     */
    private int codePointOfToken(String text, int offset) {
        var value = 0;
        for (var i = 0; i < TOKEN_LENGTH; i++) {
            var digit = digitOf(text.charAt(offset + i));
            if (digit < 0) {
                throw new IllegalArgumentException("非法密文：token 含非 base36 字符");
            }
            value = value * 36 + digit;
        }
        var cached = decodeCache.get(value);
        if (cached != null) {
            return cached;
        }
        var z = value / CHECK_RADIX;
        if (z >= FPE_SIZE || value % CHECK_RADIX != checkDigit(z)) {
            throw new IllegalArgumentException("非法密文：token 值域或校验位不符");
        }
        var codePoint = feistel(z, true);
        if (codePoint > MAX_CODEPOINT) {
            throw new IllegalArgumentException("非法密文：逆映射越界");
        }
        if (decodeCache.size() < CACHE_LIMIT) {
            decodeCache.put(value, codePoint);
        }
        return codePoint;
    }

    /**
     * 21 位域上的 Feistel 置换（11/10 位交替半区，12 轮；双向由同一轮函数序列保证可逆）
     *
     * @param value   输入（加解密方向同域 [0, 2^21)）
     * @param inverse true=逆置换（解密）
     * @return 置换结果
     */
    private int feistel(int value, boolean inverse) {
        var x = value >>> LO_BITS;
        var y = value & LO_MASK;
        if (!inverse) {
            for (var round = 0; round < FEISTEL_ROUNDS; round++) {
                var mixed = x ^ roundFunction(round, y, (round & 1) == 0 ? HI_MASK : LO_MASK);
                x = y;
                y = mixed;
            }
        } else {
            for (var round = FEISTEL_ROUNDS - 1; round >= 0; round--) {
                var mixed = y ^ roundFunction(round, x, (round & 1) == 0 ? HI_MASK : LO_MASK);
                y = x;
                x = mixed;
            }
        }
        return (x << LO_BITS) | y;
    }

    /**
     * Feistel 轮函数：HMAC-SHA256(K32, 轮次 ‖ 半区值) 取前 4 字节低位掩码
     *
     * @param round 轮次（0..11，区分同轮位宽的输入域）
     * @param half  半区值（≤11 位）
     * @param mask  输出位宽掩码（11 位或 10 位）
     * @return 轮函数输出
     */
    private int roundFunction(int round, int half, int mask) {
        var mac = threadMac.get();
        mac.update((byte) round);
        mac.update((byte) (half >>> 24));
        mac.update((byte) (half >>> 16));
        mac.update((byte) (half >>> 8));
        mac.update((byte) half);
        var digest = mac.doFinal();
        var hash = (digest[0] & 0xFF) << 24
                | (digest[1] & 0xFF) << 16
                | (digest[2] & 0xFF) << 8
                | (digest[3] & 0xFF);
        return hash & mask;
    }

    /**
     * 无密钥混合哈希校验位：把"随机 5 字符恰好通过值域"的概率压到 1/28（存量明文残余误判防护）
     *
     * @param z 置换结果
     * @return 校验位（[0, 28)）
     */
    private static int checkDigit(int z) {
        var h = z * 0x9E3779B1;
        h ^= h >>> 16;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        return (h & 0x7FFFFFFF) % CHECK_RADIX;
    }

    /**
     * token 值 → 5 字符 base36（左补 0）
     *
     * @param value token 值（< 36^5）
     * @return 5 字符 token
     */
    private static String encodeToken(int value) {
        var buf = new char[TOKEN_LENGTH];
        for (var i = TOKEN_LENGTH - 1; i >= 0; i--) {
            buf[i] = ALPHABET[value % 36];
            value /= 36;
        }
        return new String(buf);
    }

    /**
     * base36 字符 → 数值
     *
     * @param c 字符
     * @return 数值；非 [0-9a-z] 返回 -1
     */
    private static int digitOf(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 10;
        }
        return -1;
    }

    /**
     * 密钥派生：SHA-256(标签 ‖ key ‖ iv) → 32 字节 HMAC 密钥
     *
     * @param key 配置密钥
     * @param iv  配置向量
     * @return 派生密钥
     */
    private static byte[] deriveKey(String key, String iv) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(KDF_LABEL.getBytes(StandardCharsets.UTF_8));
            digest.update(key.getBytes(StandardCharsets.UTF_8));
            digest.update(iv.getBytes(StandardCharsets.UTF_8));
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * 创建线程私有 Mac 实例
     *
     * @param hmacKey 派生密钥
     * @return HmacSHA256 Mac
     */
    private static Mac createMac(byte[] hmacKey) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            return mac;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 初始化失败", e);
        }
    }

    /**
     * 读取配置项，Solon 未就绪或读取异常时返回 null，读取到空值也按 null 处理
     *
     * @param configKey 配置项 key
     * @return 配置值；缺失/异常返回 null
     */
    private static String readConfig(String configKey) {
        try {
            var value = Solon.cfg().get(configKey);
            return value == null || value.isEmpty() ? null : value;
        } catch (Throwable e) {
            log.error("读取配置项[{}]失败", configKey, e);
            return null;
        }
    }
}
