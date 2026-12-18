package com.openloom.core.strategy;

import com.easy.query.core.basic.extension.encryption.EncryptionStrategy;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.utils.FieldTokenCipher;

/**
 * 数据库列加密策略：字符级 token 密文（{@link FieldTokenCipher}，自研算法）。
 *
 * <p><b>与 {@link AESEncryptionStrategy} 并列的实体注解路径策略</b>（{@code @Encryption(strategy = FieldTokenEncryptionStrategy.class)}）；
 * 动态业务表无实体类、走 Map 路径由 FieldEncryptor 收口，两条路径共用同一算法与密钥配置
 * （{@code open-loom.colum-encrypt.key} / {@code open-loom.colum-encrypt.iv}），密文格式互通。</p>
 *
 * <p><b>like 查询</b>：注解配 {@code supportQueryLike = true} 时，easy-query 引擎对 like 入参执行
 * "剥去首尾 % → 整体加密 → 按原样补回 %"（与 FieldEncryptor.likePattern 同口径）；token 密文的
 * "密文包含子串 ⟺ 明文包含对应子串"结构性保证任意长度（含单字符、单 emoji）搜索精确命中、无漏检。</p>
 *
 * <p>注册期不校验密钥配置，首次加解密时 fail-fast（与 Map 路径口径一致）；存量旧密文/明文解密报错
 * 并指引人工处理，不做兜底。</p>
 */
public class FieldTokenEncryptionStrategy implements EncryptionStrategy {

    /** 单例（懒加载，DCL） */
    private static volatile FieldTokenEncryptionStrategy instance;

    /** 固定密钥密码器（显式注入场景；生产单例为 null，按需取 {@link FieldTokenCipher} 配置单例） */
    private final FieldTokenCipher fixedCipher;

    /**
     * 构造策略（包级可见：生产走 {@link #getInstance()} 单例，测试注入固定密钥密码器）
     *
     * @param fixedCipher 固定密钥密码器；null 表示生产路径（首次加解密时读配置）
     */
    FieldTokenEncryptionStrategy(FieldTokenCipher fixedCipher) {
        this.fixedCipher = fixedCipher;
    }

    /**
     * 获取单例（注册期不建密码器、不读配置，避免无配置环境启动失败；首次加解密时 fail-fast）
     *
     * @return 策略单例
     */
    public static FieldTokenEncryptionStrategy getInstance() {
        var local = instance;
        if (local == null) {
            synchronized (FieldTokenEncryptionStrategy.class) {
                local = instance;
                if (local == null) {
                    local = new FieldTokenEncryptionStrategy(null);
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * 加密（写路径；like 入参由引擎剥 % 后以明文核心词传入，此处整体加密）
     *
     * @param entityClass  实体类（引擎上下文，算法不区分）
     * @param propertyName 属性名（仅用于错误定位）
     * @param plaintext    明文（null 返回 null）
     * @return 密文
     */
    @Override
    public Object encrypt(Class<?> entityClass, String propertyName, Object plaintext) {
        if (plaintext == null) {
            return null;
        }
        return cipher().encrypt(plaintext.toString());
    }

    /**
     * 解密（读路径）；失败（策略切换前写入的存量数据/密钥不匹配/遭篡改）抛业务错误并指引人工处理，不原样透传
     *
     * @param entityClass  实体类（引擎上下文，算法不区分）
     * @param propertyName 属性名（错误定位用）
     * @param ciphertext   密文（null 返回 null）
     * @return 明文
     * @throws ArgumentException 密文不符 token 格式或校验失败时抛出
     */
    @Override
    public Object decrypt(Class<?> entityClass, String propertyName, Object ciphertext) {
        if (ciphertext == null) {
            return null;
        }
        try {
            return cipher().decrypt(ciphertext.toString());
        } catch (IllegalArgumentException e) {
            throw new ArgumentException("加密字段[" + propertyName + "]解密失败：可能是加密策略切换前写入的存量数据或密钥不匹配，请人工处理该字段历史数据");
        }
    }

    /**
     * 获取生效密码器：显式注入优先，否则取配置单例（首次调用读配置，密钥缺失 fail-fast）
     *
     * @return 密码器
     */
    private FieldTokenCipher cipher() {
        return fixedCipher != null ? fixedCipher : FieldTokenCipher.getInstance();
    }
}
