package com.openloom.common.utils;

import cn.hutool.core.codec.Base64;
import com.openloom.common.exception.BusinessException;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.Solon;

import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * RSA加解密工具类
 */
@XSlf4j
public class RsaUtils {
    /**
     * Rsa 公钥，与前端的privateKey为一对，与本类中的privateKey不是一对
     * （懒加载，首次使用时从配置项open-loom.rsa.public-key读取）
     */
    private static volatile String PUBLIC_KEY;
    /**
     * Rsa 私钥，与前端的publicKey为一对，与本类中的publicKey不是一对
     * （懒加载，首次使用时从配置项open-loom.rsa.private-key读取）
     */
    private static volatile String PRIVATE_KEY;
    /**
     * 是否OAEP填充（懒加载，首次使用时从配置项open-loom.rsa.mode读取，yml为静态配置仅加载一次）
     */
    private static volatile Boolean oaepMode;

    /**
     * 获取公钥（从配置open-loom.rsa.public-key懒加载读取，YAML多行折叠会自动拼成单行Base64）
     *
     * @return 公钥（配置缺失或Solon未初始化时为null）
     */
    private static String getPublicKey() {
        if (PUBLIC_KEY == null) {
            synchronized (RsaUtils.class) {
                if (PUBLIC_KEY == null) {
                    PUBLIC_KEY = Solon.cfg().get("open-loom.rsa.public-key");
                }
            }
        }
        return PUBLIC_KEY;
    }

    /**
     * 获取私钥（从配置open-loom.rsa.private-key懒加载读取，YAML多行折叠会自动拼成单行Base64）
     *
     * @return 私钥（配置缺失或Solon未初始化时为null）
     */
    private static String getPrivateKey() {
        if (PRIVATE_KEY == null) {
            synchronized (RsaUtils.class) {
                if (PRIVATE_KEY == null) {
                    PRIVATE_KEY = Solon.cfg().get("open-loom.rsa.private-key");
                }
            }
        }
        return PRIVATE_KEY;
    }

    /**
     * 当前是否使用OAEP填充
     *
     * @return 仅当配置open-loom.rsa.mode为oaep时返回true；未配置或为ecb等其他值时返回false（默认PKCS1以兼容前端链路与存量数据）
     */
    public static boolean isOaepMode() {
        if (oaepMode == null) {
            synchronized (RsaUtils.class) {
                if (oaepMode == null) {
                    oaepMode = "oaep".equalsIgnoreCase(Solon.cfg().get("open-loom.rsa.mode"));
                }
            }
        }
        return oaepMode;
    }

    /**
     * 默认私钥解密
     *
     * @param text 待解密的文本
     * @return 解密后的文本
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，新代码请使用{@link #decryptByPrivateKeyOaep(String)}；保留本方法以兼容前端链路与存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptByPrivateKey(@NonNull String text) {
        try {
            return decryptByPrivateKey(getPrivateKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 指定私钥解密
     *
     * @param privateKeyString 私钥
     * @param text             待解密的文本
     * @return 解密后的文本
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，新代码请使用{@link #decryptByPrivateKeyOaep(String, String)}；保留本方法以兼容前端链路与存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptByPrivateKey(@NonNull String privateKeyString,@NonNull String text) {
        try {
            var pkcs8EncodedKeySpec5 = new PKCS8EncodedKeySpec(Base64.decode(privateKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var privateKey = keyFactory.generatePrivate(pkcs8EncodedKeySpec5);
            //默认PKCS1填充存在Bleichenbacher攻击风险，已提供OAEP系列替代；PKCS1保留用于兼容前端链路与存量数据（mode=ecb时经分发调用）
            var cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            var result = cipher.doFinal(Base64.decode(text));
            return new String(result, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 默认私钥解密（OAEPWithSHA-256AndMGF1Padding填充）
     *
     * @param text 待解密的文本
     * @return 解密后的文本
     */
    @NonNull
    public static String decryptByPrivateKeyOaep(@NonNull String text) {
        try {
            return decryptByPrivateKeyOaep(getPrivateKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 指定私钥解密（OAEPWithSHA-256AndMGF1Padding填充）
     *
     * @param privateKeyString 私钥
     * @param text             待解密的文本
     * @return 解密后的文本
     */
    @NonNull
    public static String decryptByPrivateKeyOaep(@NonNull String privateKeyString, @NonNull String text) {
        try {
            var pkcs8EncodedKeySpec5 = new PKCS8EncodedKeySpec(Base64.decode(privateKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var privateKey = keyFactory.generatePrivate(pkcs8EncodedKeySpec5);
            //显式指定OAEP参数，确保MGF1同样使用SHA-256，与Web Crypto/OpenSSL等标准实现互通（不指定时SunJCE的MGF1默认SHA-1）
            var oaepParameterSpec = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
            var cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey, oaepParameterSpec);
            var result = cipher.doFinal(Base64.decode(text));
            return new String(result, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 默认私钥加密
     *
     * @param text 待加密的字符串
     * @return 加密后的字符串（Base64格式）
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法，新代码请勿使用；保留本方法以兼容存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptByPrivateKey(@NonNull String text) {
        try {
            return encryptByPrivateKey(getPrivateKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 指定私钥加密
     *
     * @param privateKeyString 私钥
     * @param text             待加密的字符串
     * @return 加密后的文本（Base64格式）
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法，新代码请勿使用；保留本方法以兼容存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptByPrivateKey(@NonNull String privateKeyString,@NonNull String text) {
        try {
            var pkcs8EncodedKeySpec = new PKCS8EncodedKeySpec(Base64.decode(privateKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var privateKey = keyFactory.generatePrivate(pkcs8EncodedKeySpec);
            //默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法；PKCS1保留用于兼容存量数据（mode=ecb时经分发调用）
            var cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.ENCRYPT_MODE, privateKey);
            var result = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
            return Base64.encode(result);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 默认公钥解密
     *
     * @param text 待解密文本（Base64格式）
     * @return 解密后的文本
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法，新代码请勿使用；保留本方法以兼容存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptByPublicKey(@NonNull String text) {
        try {
            return decryptByPublicKey(getPublicKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 指定公钥解密
     *
     * @param publicKeyString 公钥
     * @param text            待解密的文本（Base64格式）
     * @return 解密后的文本
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法，新代码请勿使用；保留本方法以兼容存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptByPublicKey(@NonNull String publicKeyString,@NonNull String text) {
        try {
            var x509EncodedKeySpec = new X509EncodedKeySpec(Base64.decode(publicKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var publicKey = keyFactory.generatePublic(x509EncodedKeySpec);
            //默认PKCS1填充存在Bleichenbacher攻击风险，暂无对应的OAEP方法；PKCS1保留用于兼容存量数据（mode=ecb时经分发调用）
            var cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.DECRYPT_MODE, publicKey);
            var result = cipher.doFinal(Base64.decode(text));
            return new String(result, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("解密失败！");
        }
    }

    /**
     * 默认公钥加密
     *
     * @param text 待加密文本
     * @return 加密后的文本（Base64格式）
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，新代码请使用{@link #encryptByPublicKeyOaep(String)}；保留本方法以兼容前端链路与存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptByPublicKey(@NonNull String text) {
        try {
            return encryptByPublicKey(getPublicKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 指定公钥加密
     *
     * @param publicKeyString 公钥
     * @param text            待加密的文本
     * @return 加密后的文本（Base64格式）
     * @deprecated 默认PKCS1填充存在Bleichenbacher攻击风险，新代码请使用{@link #encryptByPublicKeyOaep(String, String)}；保留本方法以兼容前端链路与存量数据（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptByPublicKey(@NonNull String publicKeyString,@NonNull String text) {
        try {
            var x509EncodedKeySpec2 = new X509EncodedKeySpec(Base64.decode(publicKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var publicKey = keyFactory.generatePublic(x509EncodedKeySpec2);
            //默认PKCS1填充存在Bleichenbacher攻击风险，已提供OAEP系列替代；PKCS1保留用于兼容前端链路与存量数据（mode=ecb时经分发调用）
            var cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            var result = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
            return Base64.encode(result);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 默认公钥加密（OAEPWithSHA-256AndMGF1Padding填充）
     *
     * @param text 待加密文本
     * @return 加密后的文本（Base64格式）
     */
    @NonNull
    public static String encryptByPublicKeyOaep(@NonNull String text) {
        try {
            return encryptByPublicKeyOaep(getPublicKey(), text);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 指定公钥加密（OAEPWithSHA-256AndMGF1Padding填充）
     *
     * @param publicKeyString 公钥
     * @param text            待加密的文本
     * @return 加密后的文本（Base64格式）
     */
    @NonNull
    public static String encryptByPublicKeyOaep(@NonNull String publicKeyString, @NonNull String text) {
        try {
            var x509EncodedKeySpec2 = new X509EncodedKeySpec(Base64.decode(publicKeyString));
            var keyFactory = KeyFactory.getInstance("RSA");
            var publicKey = keyFactory.generatePublic(x509EncodedKeySpec2);
            //显式指定OAEP参数，确保MGF1同样使用SHA-256，与Web Crypto/OpenSSL等标准实现互通（不指定时SunJCE的MGF1默认SHA-1）
            var oaepParameterSpec = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
            var cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepParameterSpec);
            var result = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
            return Base64.encode(result);
        } catch (Exception e) {
            log.catching(e);
            throw new BusinessException("加密失败！");
        }
    }

    /**
     * 构建RSA密钥对
     *
     * @return 生成后的公私钥信息
     */
    @NonNull
    public static RsaKeyPair generateKeyPair() {
        try {
            var keyPairGenerator = KeyPairGenerator.getInstance("RSA");
            keyPairGenerator.initialize(2048);//只影响新生成的密钥对
            var keyPair = keyPairGenerator.generateKeyPair();
            var rsaPublicKey = (RSAPublicKey) keyPair.getPublic();
            var rsaPrivateKey = (RSAPrivateKey) keyPair.getPrivate();
            var publicKeyString = Base64.encode(rsaPublicKey.getEncoded());
            var privateKeyString = Base64.encode(rsaPrivateKey.getEncoded());
            return new RsaKeyPair(publicKeyString, privateKeyString);
        } catch (NoSuchAlgorithmException e) {
            log.catching(e);
            throw new BusinessException("生成密钥对失败！");
        }
    }

    /**
     * RSA密钥对对象
     *
     * @param publicKey  公钥
     * @param privateKey 私钥
     */
    public record RsaKeyPair(String publicKey, String privateKey) {
    }
}
