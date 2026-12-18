package com.openloom.common.utils;

import cn.hutool.crypto.digest.BCrypt;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 密码哈希工具类
 * 新密码统一使用bcrypt慢哈希（自带随机盐）；历史数据为sha256(密码+盐+用户ID)摘要，
 * 校验时按存储值格式自动识别算法，供登录静默升级与各改密链路收口使用。
 */
@XSlf4j
public class PasswordUtils {
    /**
     * bcrypt行在盐列的固定标记
     * bcrypt自带随机盐、盐列语义退化为格式标记；三张表的盐列均为NOT NULL，
     * 且Oracle中空串等价于NULL，故不能写入空串
     */
    public static final String BCRYPT_SALT = "bcrypt";

    /**
     * bcrypt计算强度（cost），迭代次数为2的cost次方
     */
    public static final int BCRYPT_COST = 10;

    /**
     * 生成bcrypt密码哈希
     *
     * @param rawPwd 密码明文
     * @return bcrypt哈希串（60字符，$2a$开头）
     */
    @NonNull
    public static String encode(@NonNull String rawPwd) {
        return BCrypt.hashpw(rawPwd, BCrypt.gensalt(BCRYPT_COST));
    }

    /**
     * 判断存储值是否为bcrypt格式
     *
     * @param storedHash 存储的密码哈希
     * @return true-bcrypt格式
     */
    public static boolean isBcrypt(@Nullable String storedHash) {
        return storedHash != null && storedHash.startsWith("$2");
    }

    /**
     * 判断存储值是否为历史sha256格式（64位hex）
     *
     * @param storedHash 存储的密码哈希
     * @return true-历史sha256格式
     */
    public static boolean isLegacy(@Nullable String storedHash) {
        return storedHash != null && storedHash.length() == 64 && !isBcrypt(storedHash);
    }

    /**
     * 校验密码是否与存储的哈希匹配（自动识别bcrypt与历史sha256两种格式）
     * 历史格式保持原有摘要口径：sha256(密码+盐+用户ID)，拼接不做空值归一化，避免与存量哈希口径漂移
     *
     * @param rawPwd     密码明文
     * @param storedHash 存储的密码哈希
     * @param salt       盐（历史格式使用，bcrypt格式忽略）
     * @param userId     用户ID（历史格式使用，bcrypt格式忽略）
     * @return 是否匹配
     */
    public static boolean matches(@Nullable String rawPwd, @Nullable String storedHash, @Nullable String salt, @Nullable Long userId) {
        if (StringUtils.isEmpty(rawPwd) || StringUtils.isEmpty(storedHash)) {
            return false;
        }
        try {
            if (isBcrypt(storedHash)) {
                return BCrypt.checkpw(rawPwd, storedHash);
            }
            return MessageDigest.isEqual(storedHash.getBytes(StandardCharsets.UTF_8),
                    HashUtils.sha256(rawPwd + salt + userId).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            log.warn("密码哈希校验异常（按不匹配处理）", e);
            return false;
        }
    }
}
