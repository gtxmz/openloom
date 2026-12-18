package com.openloom.core.utils;

import cn.hutool.core.codec.Base32;
import cn.hutool.crypto.digest.otp.HOTP;
import cn.hutool.crypto.digest.otp.TOTP;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;

/**
 * 登录令牌（TOTP，RFC 6238）工具类。
 * <p>
 * 采用HmacSHA1、6位动态码、30秒步长，兼容Google/Microsoft Authenticator等标准验证器。
 */
public class TotpUtils {
    /**
     * 动态码步长（秒），与标准验证器默认值一致
     */
    private static final int PERIOD_SECONDS = 30;
    /**
     * 动态码位数
     */
    private static final int DIGITS = 6;
    /**
     * 校验允许的时钟偏差（前后各1个步长）
     */
    private static final int OFFSET_WINDOWS = 1;

    private TotpUtils() {
    }

    /**
     * 生成随机的TOTP共享密钥
     *
     * @return Base32编码的共享密钥（160位随机种子）
     */
    public static String generateSecret() {
        return HOTP.generateSecretKey(20);
    }

    /**
     * 构建验证器扫码绑定的otpauth链接
     *
     * @param issuer  签发方名称（显示在验证器条目中，通常为系统名称）
     * @param account 账号名（显示在验证器条目中）
     * @param secret  Base32编码的共享密钥
     * @return otpauth://totp/... 链接
     */
    public static String buildOtpAuthUri(String issuer, String account, String secret) {
        return "otpauth://totp/" + urlEncode(issuer) + ":" + urlEncode(account)
                + "?secret=" + urlEncode(secret)
                + "&issuer=" + urlEncode(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS
                + "&period=" + PERIOD_SECONDS;
    }

    /**
     * 生成指定时刻的动态码
     *
     * @param secret Base32编码的共享密钥
     * @param time   生成时刻
     * @return 6位动态码（含前导零）
     */
    public static String generate(String secret, Instant time) {
        return String.format("%0" + DIGITS + "d", new TOTP(Base32.decode(secret)).generate(time));
    }

    /**
     * 校验当前时刻的动态码是否有效（允许前后各1个时间步长的时钟偏差）
     *
     * @param secret Base32编码的共享密钥
     * @param code   待校验的动态码（6位数字）
     * @return 校验是否通过
     */
    public static boolean verify(String secret, String code) {
        return verify(secret, code, Instant.now());
    }

    /**
     * 校验指定时刻的动态码是否有效（允许前后各1个时间步长的时钟偏差）
     *
     * @param secret Base32编码的共享密钥
     * @param code   待校验的动态码（6位数字）
     * @param time   校验基准时刻
     * @return 校验是否通过
     */
    public static boolean verify(String secret, String code, Instant time) {
        if (secret == null || secret.isEmpty() || code == null || !code.matches("\\d{" + DIGITS + "}")) {
            return false;
        }
        byte[] codeBytes = code.getBytes(StandardCharsets.UTF_8);
        for (int i = -OFFSET_WINDOWS; i <= OFFSET_WINDOWS; i++) {
            String expected = generate(secret, time.plus(Duration.ofSeconds((long) i * PERIOD_SECONDS)));
            //恒定时间比较，避免通过响应时间差探测动态码
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), codeBytes)) {
                return true;
            }
        }
        return false;
    }

    /**
     * URL编码（空格编码为%20，符合otpauth链接规范）
     *
     * @param value 待编码文本
     * @return 编码后的文本
     */
    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
