package com.openloom.core.service.impl.configSync;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.HttpRequestException;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncAuthDTO;
import com.openloom.core.domain.configSync.SyncAuthResult;
import com.openloom.core.domain.configSync.SyncInventoryQuery;
import com.openloom.core.domain.configSync.SyncInventoryResult;
import com.openloom.core.domain.configSync.SyncPackage;
import com.openloom.core.domain.configSync.SyncPreviewResult;
import com.openloom.core.domain.configSync.SysConfigSyncSourceEntity;
import com.openloom.core.kernel.http.HttpResult;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.MediaType;
import org.noear.solon.annotation.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 配置同步远端客户端（测试区侧）：以 HTTPS 调用正式区接收端接口，凭据只在内存中使用、不落日志。
 * <p>
 * 传输安全分级：https 一律允许；http 仅在目标环境显式勾选「内网直连」且主机确为私网/回环地址时允许，
 * 其余情况在发起请求前直接拒绝，避免凭据明文走公网。
 * <p>
 * 包体一律 gzip 压缩（配置包可达数十 MB），响应按 gzip 魔数判断是否需要解压。
 */
@XSlf4j
@Component
public class ConfigSyncRemoteClient {
    /**
     * 接收端接口前缀（正式区侧）
     */
    public static final String RECEIVE_PREFIX = "/configSync/receive";
    /**
     * 同步令牌请求头
     */
    public static final String TOKEN_HEADER = "X-Config-Sync-Token";
    /**
     * 连接超时（秒）
     */
    private static final int CONNECT_TIMEOUT_SECONDS = 10;
    /**
     * 单次请求超时（秒）：整包预检/落库可能耗时较长
     */
    private static final int REQUEST_TIMEOUT_SECONDS = 180;
    /**
     * JSON 请求体类型（显式带字符集，避免 OkHttp 自动追加 charset）
     */
    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=UTF-8");

    /**
     * 调用正式区凭据认证接口
     *
     * @param source   目标环境
     * @param account  超管账号
     * @param password 密码
     * @param totpCode 动态码
     * @return 同步令牌
     */
    public SyncAuthResult auth(SysConfigSyncSourceEntity source, String account, String password, String totpCode) {
        var dto = new SyncAuthDTO();
        dto.setAccount(account);
        dto.setPassword(password);
        dto.setTotpCode(totpCode);
        var data = postForData(source, RECEIVE_PREFIX + "/auth", dto, null);
        return toObject(data, SyncAuthResult.class);
    }

    /**
     * 调用正式区现状摘要接口
     *
     * @param source 目标环境
     * @param token  同步令牌
     * @param query  源侧全量对象清单
     * @return 目标侧摘要（目标对象摘要 + 目标多出清单）与轮换后的新令牌
     */
    public RemoteResult<SyncInventoryResult> inventory(SysConfigSyncSourceEntity source, String token, SyncInventoryQuery query) {
        var envelope = postForEnvelope(source, RECEIVE_PREFIX + "/inventory", query, token);
        return new RemoteResult<>(toObject(envelope.data(), SyncInventoryResult.class), envelope.token());
    }

    /**
     * 调用正式区预检接口
     *
     * @param source 目标环境
     * @param token  同步令牌
     * @param pkg    同步包
     * @return 逐行预检结论与轮换后的新令牌
     */
    public RemoteResult<SyncPreviewResult> preview(SysConfigSyncSourceEntity source, String token, SyncPackage pkg) {
        var envelope = postForEnvelope(source, RECEIVE_PREFIX + "/preview", pkg, token);
        return new RemoteResult<>(toObject(envelope.data(), SyncPreviewResult.class), envelope.token());
    }

    /**
     * 调用正式区执行接口
     *
     * @param source 目标环境
     * @param token  同步令牌
     * @param pkg    同步包
     * @return 执行结果与轮换后的新令牌
     */
    public RemoteResult<SyncApplyResult> apply(SysConfigSyncSourceEntity source, String token, SyncPackage pkg) {
        var envelope = postForEnvelope(source, RECEIVE_PREFIX + "/apply", pkg, token);
        return new RemoteResult<>(toObject(envelope.data(), SyncApplyResult.class), envelope.token());
    }

    /**
     * 远端调用结果：业务数据 + 接收端随响应头下发的轮换令牌。
     * <p>同步令牌为一次性：接收端校验通过即删除旧令牌、生成新令牌并回写响应头，
     * 调用方必须持新令牌发起下一次调用，否则旧令牌立即失效。</p>
     *
     * @param data  业务数据（响应体 data 节点转换结果）
     * @param token 轮换后的新令牌（接收端未轮换时为 null）
     * @param <T>   业务数据类型
     */
    public record RemoteResult<T>(T data, String token) {
    }

    /**
     * 响应包装体：data 节点 + 响应头中的轮换令牌
     *
     * @param data  data 节点
     * @param token 轮换后的新令牌
     */
    private record Envelope(Object data, String token) {
    }

    /**
     * 规范化并校验目标环境地址：https 直接放行；http 要求显式内网直连且主机为私网/回环地址
     *
     * @param url      环境地址
     * @param innerNet 是否已勾选「内网直连」
     * @return 去掉末尾斜杠的规范化地址
     */
    public static String normalizeUrl(String url, Boolean innerNet) {
        if (StringUtils.isEmpty(url)) {
            throw new ArgumentException("目标环境地址不能为空");
        }
        var trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new ArgumentException("目标环境地址格式不正确：" + url);
        }
        var scheme = uri.getScheme();
        if ("https".equalsIgnoreCase(scheme)) {
            return trimmed;
        }
        if (!"http".equalsIgnoreCase(scheme)) {
            throw new ArgumentException("目标环境地址必须以 http:// 或 https:// 开头");
        }
        if (!Boolean.TRUE.equals(innerNet)) {
            throw new NotAllowedException("目标环境为非 HTTPS 地址，需先勾选「内网直连」（连接未加密，仅限私网使用）");
        }
        var host = uri.getHost();
        if (StringUtils.isEmpty(host) || !IpUtils.isInternalIP(host)) {
            throw new NotAllowedException("目标环境不是私网/回环地址，禁止以 HTTP 方式连接，请改用 HTTPS");
        }
        return trimmed;
    }

    /**
     * 组装完整请求地址（含传输安全校验）
     *
     * @param source 目标环境
     * @param path   接口路径
     * @return 完整地址
     */
    private String endpoint(SysConfigSyncSourceEntity source, String path) {
        return normalizeUrl(source.getUrl(), source.getInnerNet()) + path;
    }

    /**
     * 发送 POST 请求并返回响应体中的 data 节点
     *
     * @param source  目标环境
     * @param path    接口路径
     * @param payload 请求载荷
     * @param token   同步令牌（认证接口传 null）
     * @return data 节点（Map/List 或标量）
     */
    private Object postForData(SysConfigSyncSourceEntity source, String path, Object payload, String token) {
        return postForEnvelope(source, path, payload, token).data();
    }

    /**
     * 发送 POST 请求并返回 data 节点与响应头中轮换出的新令牌
     *
     * @param source  目标环境
     * @param path    接口路径
     * @param payload 请求载荷
     * @param token   同步令牌（认证接口传 null）
     * @return data 节点与新令牌
     */
    private Envelope postForEnvelope(SysConfigSyncSourceEntity source, String path, Object payload, String token) {
        var url = endpoint(source, path);
        var body = gzip(JsonUtils.serialize(payload));
        HttpResult result;
        try {
            // 不跟随重定向，避免凭据被转发到未校验的地址
            var http = HttpSupport.post(url)
                    .client(b -> b.connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
                            .readTimeout(Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS))
                            .writeTimeout(Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS))
                            .followRedirects(false)
                            .followSslRedirects(false))
                    .header("Content-Encoding", "gzip")
                    .header("Accept", "application/json")
                    .rawBody(body, JSON_MEDIA_TYPE);
            if (StringUtils.isNotEmpty(token)) {
                http.header(TOKEN_HEADER, token);
            }
            result = http.executeResult();
        } catch (HttpRequestException e) {
            throw new BusinessException("连接正式区失败：" + e.getMessage());
        }
        var text = new String(ungzip(result.bodyBytes()), StandardCharsets.UTF_8);
        var data = parseData(text, result.statusCode(), url);
        return new Envelope(data, rotatedToken(result.headers()));
    }

    /**
     * 从响应头中取出接收端轮换下发的新令牌（头名大小写不敏感）
     *
     * @param headers 响应头
     * @return 新令牌（未下发时返回 null）
     */
    private String rotatedToken(Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        for (var entry : headers.entrySet()) {
            if (entry.getKey() == null || !TOKEN_HEADER.equalsIgnoreCase(entry.getKey())) {
                continue;
            }
            var values = entry.getValue();
            if (values == null || values.isEmpty()) {
                return null;
            }
            var value = values.get(0);
            return StringUtils.isEmpty(value) ? null : value.trim();
        }
        return null;
    }

    /**
     * 解析响应包装体，返回成功响应中的 data 节点
     *
     * @param text       响应正文
     * @param statusCode HTTP 状态码
     * @param url        请求地址（错误提示用）
     * @return data 节点
     */
    private Object parseData(String text, int statusCode, String url) {
        Map<?, ?> envelope;
        try {
            envelope = JsonUtils.deserialize(text, Map.class);
        } catch (Exception e) {
            throw new BusinessException("正式区返回了无法解析的响应（HTTP " + statusCode + "）："
                    + StringUtils.substringBefore(text, "\n"));
        }
        if (envelope == null) {
            throw new BusinessException("正式区返回了空响应（HTTP " + statusCode + "）");
        }
        var code = envelope.get("code");
        if (code instanceof Number number && number.intValue() != 200) {
            var msg = envelope.get("msg");
            throw new BusinessException("正式区拒绝请求：" + (msg == null ? "HTTP " + statusCode : msg));
        }
        if (statusCode >= 400) {
            throw new BusinessException("正式区返回异常状态：HTTP " + statusCode + "，地址 " + url);
        }
        return envelope.get("data");
    }

    /**
     * 将 data 节点转为目标类型
     *
     * @param data  data 节点
     * @param clazz 目标类型
     * @param <T>   目标类型
     * @return 转换结果
     */
    private <T> T toObject(Object data, Class<T> clazz) {
        if (data == null) {
            return null;
        }
        return JsonUtils.deserialize(JsonUtils.serialize(data), clazz);
    }

    /**
     * gzip 压缩
     *
     * @param text 原始文本
     * @return 压缩字节
     */
    private byte[] gzip(String text) {
        var buffer = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(buffer)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new BusinessException("同步包压缩失败：" + e.getMessage());
        }
        return buffer.toByteArray();
    }

    /**
     * 按 gzip 魔数判断并解压响应体
     *
     * @param bytes 响应字节
     * @return 解压后的字节（非 gzip 原样返回）
     */
    private byte[] ungzip(byte[] bytes) {
        if (bytes == null || bytes.length < 2) {
            return bytes == null ? new byte[0] : bytes;
        }
        var gzipMagic = (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b;
        if (!gzipMagic) {
            return bytes;
        }
        try (var in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new BusinessException("正式区响应解压失败：" + e.getMessage());
        }
    }
}
