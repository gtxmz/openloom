package com.openloom.common.utils;

import org.jspecify.annotations.NonNull;
import org.noear.solon.Solon;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES加解密工具类
 */
public class AesUtils {
    /**
     * GCM模式的IV字节长度
     */
    private static final int GCM_IV_LENGTH = 12;
    /**
     * GCM模式认证标签的比特长度
     */
    private static final int GCM_TAG_LENGTH = 128;

    /**
     * 默认密码（懒加载，首次使用时从配置项open-loom.aes.pwd读取）
     */
    private static volatile String password;
    /**
     * 是否GCM模式（懒加载，首次使用时从配置项open-loom.aes.mode读取，yml为静态配置仅加载一次）
     */
    private static volatile Boolean gcmMode;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * 获取默认密码（从配置open-loom.aes.pwd懒加载读取）
     *
     * @return 密码（配置缺失或Solon未初始化时为null）
     */
    private static String getPassword() {
        if (password == null) {
            synchronized (AesUtils.class) {
                if (password == null) {
                    password = Solon.cfg().get("open-loom.aes.pwd");
                }
            }
        }
        return password;
    }

    /**
     * 当前是否使用GCM模式
     *
     * @return 仅当配置open-loom.aes.mode为gcm时返回true；未配置或为ecb等其他值时返回false（默认ECB以兼容存量密文）
     */
    public static boolean isGcmMode() {
        if (gcmMode == null) {
            synchronized (AesUtils.class) {
                if (gcmMode == null) {
                    gcmMode = "gcm".equalsIgnoreCase(Solon.cfg().get("open-loom.aes.mode"));
                }
            }
        }
        return gcmMode;
    }

    /**
     * 使用指定密码以ECB模式加密成byte数组
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的byte数组
     * @throws Exception 异常
     */
    private static byte[] encrypt(@NonNull String str, @NonNull String pwd) throws Exception {
        var passwordBytes = pwd.getBytes(StandardCharsets.UTF_8);
        var secretKey = new SecretKeySpec(passwordBytes, "AES");
        //ECB模式存在已知安全风险（相同明文块产生相同密文块），已提供GCM系列替代；ECB保留用于兼容存量密文（mode=ecb时经分发调用）
        var cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(1, secretKey);
        return cipher.doFinal(str.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 使用指定密码以GCM模式加密成byte数组（随机生成IV，输出格式：IV + 密文 + 认证标签）
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的byte数组
     * @throws Exception 异常
     */
    private static byte[] encryptGcm(@NonNull String str, @NonNull String pwd) throws Exception {
        var passwordBytes = pwd.getBytes(StandardCharsets.UTF_8);
        var secretKey = new SecretKeySpec(passwordBytes, "AES");
        var iv = new byte[GCM_IV_LENGTH];
        SECURE_RANDOM.nextBytes(iv);
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
        var encrypted = cipher.doFinal(str.getBytes(StandardCharsets.UTF_8));
        var result = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, result, 0, iv.length);
        System.arraycopy(encrypted, 0, result, iv.length, encrypted.length);
        return result;
    }

    /**
     * 使用默认密码以ECB模式加密成byte数组
     *
     * @param str 待加密的字符串
     * @return 加密后的byte数组
     * @throws Exception 异常
     */
    private static byte[] encrypt(@NonNull String str) throws Exception {
        return encrypt(str, getPassword());
    }

    /**
     * 使用指定密码加密成Base64格式的字符串
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的字符串（Base64格式）
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #encryptToBase64Gcm(String, String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptToBase64(@NonNull String str, @NonNull String pwd) throws Exception {
        return Base64.getEncoder().encodeToString(encrypt(str, pwd));
    }

    /**
     * 使用默认密码加密成Base64格式的字符串
     *
     * @param str 待加密的字符串
     * @return 加密后的字符串（Base64格式）
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #encryptToBase64Gcm(String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptToBase64(@NonNull String str) throws Exception {
        return Base64.getEncoder().encodeToString(encrypt(str));
    }

    /**
     * 使用指定密码以GCM模式加密成Base64格式的字符串
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的字符串（Base64格式）
     * @throws Exception 异常
     */
    @NonNull
    public static String encryptToBase64Gcm(@NonNull String str, @NonNull String pwd) throws Exception {
        return Base64.getEncoder().encodeToString(encryptGcm(str, pwd));
    }

    /**
     * 使用默认密码以GCM模式加密成Base64格式的字符串
     *
     * @param str 待加密的字符串
     * @return 加密后的字符串（Base64格式）
     * @throws Exception 异常
     */
    @NonNull
    public static String encryptToBase64Gcm(@NonNull String str) throws Exception {
        return Base64.getEncoder().encodeToString(encryptGcm(str, getPassword()));
    }

    /**
     * 使用指定密码加密成16进制格式的字符串
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的字符串（16进制格式）
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #encryptToHexGcm(String, String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptToHex(@NonNull String str, @NonNull String pwd) throws Exception {
        return StringUtils.bytesToHex(encrypt(str, pwd));
    }

    /**
     * 使用默认密码加密成16进制格式的字符串
     *
     * @param str 待加密的字符串
     * @return 加密后的字符串（16进制格式）
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #encryptToHexGcm(String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String encryptToHex(@NonNull String str) throws Exception {
        return StringUtils.bytesToHex(encrypt(str));
    }

    /**
     * 使用指定密码以GCM模式加密成16进制格式的字符串
     *
     * @param str 待加密的字符串
     * @param pwd 密码
     * @return 加密后的字符串（16进制格式）
     * @throws Exception 异常
     */
    @NonNull
    public static String encryptToHexGcm(@NonNull String str, @NonNull String pwd) throws Exception {
        return StringUtils.bytesToHex(encryptGcm(str, pwd));
    }

    /**
     * 使用默认密码以GCM模式加密成16进制格式的字符串
     *
     * @param str 待加密的字符串
     * @return 加密后的字符串（16进制格式）
     * @throws Exception 异常
     */
    @NonNull
    public static String encryptToHexGcm(@NonNull String str) throws Exception {
        return StringUtils.bytesToHex(encryptGcm(str, getPassword()));
    }

    /**
     * 用指定密码以ECB模式解密字节数组为原始字符串
     *
     * @param bytes 待解密的字节数组
     * @param pwd   密码
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    private static String decrypt(byte[] bytes, @NonNull String pwd) throws Exception {
        if (bytes == null || bytes.length == 0)
            return StringUtils.EMPTY_STRING;
        var passwordBytes = pwd.getBytes(StandardCharsets.UTF_8);
        var secretKey = new SecretKeySpec(passwordBytes, "AES");
        //ECB模式存在已知安全风险（相同明文块产生相同密文块），已提供GCM系列替代；ECB保留用于兼容存量密文（mode=ecb时经分发调用）
        var cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(2, secretKey);
        byte[] original = cipher.doFinal(bytes);
        return new String(original, StandardCharsets.UTF_8);
    }

    /**
     * 用指定密码以GCM模式解密字节数组为原始字符串（输入格式：IV + 密文 + 认证标签）
     *
     * @param bytes 待解密的字节数组
     * @param pwd   密码
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    private static String decryptGcm(byte[] bytes, @NonNull String pwd) throws Exception {
        if (bytes == null || bytes.length == 0)
            return StringUtils.EMPTY_STRING;
        var passwordBytes = pwd.getBytes(StandardCharsets.UTF_8);
        var secretKey = new SecretKeySpec(passwordBytes, "AES");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH, bytes, 0, GCM_IV_LENGTH));
        byte[] original = cipher.doFinal(bytes, GCM_IV_LENGTH, bytes.length - GCM_IV_LENGTH);
        return new String(original, StandardCharsets.UTF_8);
    }

    /**
     * 用默认密码以ECB模式解密字节数组为原始字符串
     *
     * @param bytes 字节数组
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    private static String decrypt(byte[] bytes) throws Exception {
        return decrypt(bytes, getPassword());
    }

    /**
     * 用指定密码将Base64格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（Base64格式）
     * @param pwd 密码
     * @return 解密后的字符串
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #decryptFormBase64Gcm(String, String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptFormBase64(@NonNull String str, @NonNull String pwd) throws Exception {
        return decrypt(Base64.getDecoder().decode(str), pwd);
    }

    /**
     * 用默认密码将Base64格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（Base64格式）
     * @return 解密后的字符串
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #decryptFormBase64Gcm(String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptFormBase64(@NonNull String str) throws Exception {
        return decrypt(Base64.getDecoder().decode(str));
    }

    /**
     * 用指定密码以GCM模式将Base64格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（Base64格式）
     * @param pwd 密码
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    public static String decryptFormBase64Gcm(@NonNull String str, @NonNull String pwd) throws Exception {
        return decryptGcm(Base64.getDecoder().decode(str), pwd);
    }

    /**
     * 用默认密码以GCM模式将Base64格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（Base64格式）
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    public static String decryptFormBase64Gcm(@NonNull String str) throws Exception {
        return decryptGcm(Base64.getDecoder().decode(str), getPassword());
    }

    /**
     * 用指定密码将16进制格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（16进制格式）
     * @param pwd 密码
     * @return 解密后的字符串
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #decryptFormHexGcm(String, String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptFormHex(@NonNull String str, @NonNull String pwd) throws Exception {
        return decrypt(StringUtils.hexToBytes(str), pwd);
    }

    /**
     * 用默认密码将16进制格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（16进制格式）
     * @return 解密后的字符串
     * @throws Exception 异常
     * @deprecated ECB模式存在已知安全风险（相同明文块产生相同密文块），新代码请使用{@link #decryptFormHexGcm(String)}；保留本方法以兼容存量密文（mode=ecb时经分发调用）
     */
    @Deprecated
    @NonNull
    public static String decryptFormHex(@NonNull String str) throws Exception {
        return decrypt(StringUtils.hexToBytes(str));
    }

    /**
     * 用指定密码以GCM模式将16进制格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（16进制格式）
     * @param pwd 密码
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    public static String decryptFormHexGcm(@NonNull String str, @NonNull String pwd) throws Exception {
        return decryptGcm(StringUtils.hexToBytes(str), pwd);
    }

    /**
     * 用默认密码以GCM模式将16进制格式的字符串解密为原始字符串
     *
     * @param str 待解密的字符串（16进制格式）
     * @return 解密后的字符串
     * @throws Exception 异常
     */
    @NonNull
    public static String decryptFormHexGcm(@NonNull String str) throws Exception {
        return decryptGcm(StringUtils.hexToBytes(str), getPassword());
    }
}
