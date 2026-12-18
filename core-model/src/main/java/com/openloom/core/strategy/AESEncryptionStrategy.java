package com.openloom.core.strategy;

import com.easy.query.core.basic.extension.encryption.EncryptionStrategy;
import com.openloom.common.utils.AesUtils;
import lombok.Getter;

/**
 * 数据库列加密，该加密方法不支持like查询加密的列
 */
public class AESEncryptionStrategy implements EncryptionStrategy {
    @Getter
    //使用单例模式，避免创建多个对象实例，耗费内存
    private static final AESEncryptionStrategy instance = new AESEncryptionStrategy();

    private AESEncryptionStrategy() {
        //私有化构造函数，避免创建多个对象实例，耗费内存
    }

    @Override
    @SuppressWarnings("deprecation")
    public Object encrypt(Class<?> entityClass, String propertyName, Object plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            return AesUtils.isGcmMode() ? AesUtils.encryptToBase64Gcm(plaintext.toString()) : AesUtils.encryptToBase64(plaintext.toString());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public Object decrypt(Class<?> entityClass, String propertyName, Object ciphertext) {
        if (ciphertext == null) {
            return null;
        }
        try {
            return AesUtils.isGcmMode() ? AesUtils.decryptFormBase64Gcm(ciphertext.toString()) : AesUtils.decryptFormBase64(ciphertext.toString());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
