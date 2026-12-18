package com.openloom.common.utils;

import cn.hutool.crypto.digest.DigestAlgorithm;
import cn.hutool.crypto.digest.Digester;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 哈希计算工具类
 */
@XSlf4j
public class HashUtils {
    /**
     * 对字符串进行MD5运算
     *
     * @param s 待运算的字符串
     * @return MD5结果（16进制格式）
     */
    @NonNull
    public static String md5(@Nullable String s) {
        if (StringUtils.isEmpty(s)) {
            return "";
        }
        return md5(s.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 对文件进行MD5运算（流式分块摘要，避免大文件一次性加载到内存）
     *
     * @param file 待运算的文件
     * @return MD5结果（16进制格式）
     */
    @NonNull
    public static String md5(@Nullable File file) {
        if (file == null) {
            return "";
        }
        return (new Digester(DigestAlgorithm.MD5)).digestHex(file);
    }

    /**
     * 对输入流进行MD5运算（分块读取计算，避免大流一次性加载到内存）
     * 注意：本方法不关闭传入的输入流，由调用方负责关闭
     *
     * @param is 待运算的输入流
     * @return MD5结果（16进制格式）
     */
    @NonNull
    public static String md5(@Nullable InputStream is) {
        if (is == null) {
            return "";
        }
        try {
            var algorithm = MessageDigest.getInstance("MD5");
            var buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) != -1) {
                algorithm.update(buffer, 0, len);
            }
            return StringUtils.bytesToHex(algorithm.digest());
        } catch (Throwable e) {
            log.error("MD5 Error...", e);
        }
        return "";
    }

    /**
     * 对字节数组进行MD5运算
     *
     * @param bytes 待运算的字节数组
     * @return MD5结果（16进制格式）
     */
    @NonNull
    public static String md5(byte[] bytes) {
        if (bytes == null) {
            return "";
        }
        try {
            var algorithm = MessageDigest.getInstance("MD5");
            algorithm.reset();
            algorithm.update(bytes);
            return new String(StringUtils.bytesToHex(algorithm.digest()).getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            log.error("MD5 Error...", e);
        }
        return "";
    }

    /**
     * 对字符串进行sha256运算
     *
     * @param s 待运算的字符串
     * @return sha256结果（16进制格式）
     */
    @NonNull
    public static String sha256(@Nullable String s) {
        if (StringUtils.isEmpty(s)) {
            return "";
        }
        return (new Digester(DigestAlgorithm.SHA256)).digestHex(s);
    }

    /**
     * 对文件进行sha256运算
     *
     * @param file 待运算的文件
     * @return sha256结果（16进制格式）
     */
    @NonNull
    public static String sha256(@Nullable File file) {
        if (file == null) {
            return "";
        }
        return (new Digester(DigestAlgorithm.SHA256)).digestHex(file);
    }

    /**
     * 对输入流进行sha256运算
     *
     * @param is 待运算的输入流
     * @return sha256结果（16进制格式）
     */
    @NonNull
    public static String sha256(@Nullable InputStream is) {
        if (is == null) {
            return "";
        }
        return (new Digester(DigestAlgorithm.SHA256)).digestHex(is);
    }

    /**
     * 对字节数组进行sha256运算
     *
     * @param bytes 待运算的字节数组
     * @return sha256结果（16进制格式）
     */
    @NonNull
    public static String sha256(byte[] bytes) {
        if (bytes == null) {
            return "";
        }
        return (new Digester(DigestAlgorithm.SHA256)).digestHex(bytes);
    }
}
