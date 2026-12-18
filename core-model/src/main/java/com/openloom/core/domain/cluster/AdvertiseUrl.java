package com.openloom.core.domain.cluster;

import java.net.URI;

/**
 * 节点对外服务地址：统一解析 advertise URL，供注册与透明转发使用
 *
 * @param url  完整地址（protocol://host:port）
 * @param host 主机
 * @param port 端口
 */
public record AdvertiseUrl(String url, String host, int port) {
    /**
     * 解析对外服务地址
     *
     * @param raw 配置值
     * @return 解析结果；配置为空或非法时返回 null
     */
    public static AdvertiseUrl parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        var value = raw.trim();
        try {
            var uri = URI.create(value);
            var host = uri.getHost();
            if (host == null || host.isBlank()) {
                return null;
            }
            var scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            var port = uri.getPort();
            if (port <= 0) {
                port = "https".equalsIgnoreCase(scheme) ? 443 : 80;
            }
            return new AdvertiseUrl(value, host, port);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
