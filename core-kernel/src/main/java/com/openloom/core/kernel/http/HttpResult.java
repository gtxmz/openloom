package com.openloom.core.kernel.http;

import java.util.List;
import java.util.Map;

/**
 * 直连请求的原始响应结果。
 *
 * <p>由 {@code HttpSupport#executeResult()} 返回，携带状态码、响应头与响应体，
 * 供需要自行判定状态、读取响应头或处理二进制内容的调用方使用。</p>
 *
 * @param statusCode HTTP状态码
 * @param headers    响应头，key为头名称，value为同名头的全部取值
 * @param bodyBytes  响应体字节，无响应体时为空数组
 * @param bodyText   按响应Content-Type的字符集解码后的响应体文本，字符集缺省UTF-8
 */
public record HttpResult(int statusCode, Map<String, List<String>> headers, byte[] bodyBytes, String bodyText) {
    /**
     * 判断HTTP状态码是否为2xx
     *
     * @return true表示2xx
     */
    public boolean successful() {
        return statusCode >= 200 && statusCode < 300;
    }
}
