package com.openloom.core.service.impl.log.export;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.log.LogExportTokenPayload;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.log.ILogFileExportNodeService;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 节点侧进程日志导出服务：签发/校验一次性内部令牌，按日期范围流式输出本节点有序明文事件。
 */
@Component
@Valid
@XSlf4j
public class LogFileExportNodeService implements ILogFileExportNodeService {
    /**
     * 内部令牌有效期（秒）
     */
    public static final int TOKEN_TTL_SECONDS = 120;

    @Inject
    private ICacheService cacheService;
    @Inject
    private LogFileLocator locator;
    @Inject
    private LogExportProperties properties;

    @Override
    public String issueToken(Long taskId, String nodeId, String ip) {
        var token = StringUtils.randomString(32);
        var payload = new LogExportTokenPayload();
        payload.setTaskId(taskId);
        payload.setNodeId(nodeId);
        payload.setIp(ip);
        payload.setExpireAt(System.currentTimeMillis() + TOKEN_TTL_SECONDS * 1000L);
        cacheService.store(CacheKey.LOG_FILE_EXPORT_TOKEN + token, payload, TOKEN_TTL_SECONDS);
        return token;
    }

    @Override
    public void stream(String token, String dateFrom, String dateTo, Context ctx) throws IOException {
        var payload = consumeToken(token, ctx);
        var from = LogExportDates.parse(dateFrom, "起始日期");
        var to = LogExportDates.parse(dateTo, "结束日期");
        if (from.isAfter(to)) {
            throw new NotAllowedException("起始日期不能晚于结束日期");
        }
        var files = locator.listForRange(from, to);
        long totalBytes = 0;
        for (var ref : files) {
            totalBytes += LogFileLocator.uncompressedSize(ref);
        }
        ctx.contentType("text/plain");
        ctx.charset("utf-8");
        ctx.headerSet(LogExportRemoteClient.TOTAL_BYTES_HEADER, String.valueOf(totalBytes));
        ctx.headerSet(LogExportRemoteClient.NODE_ID_HEADER, payload.getNodeId());
        ctx.headerSet(LogExportRemoteClient.FILE_COUNT_HEADER, String.valueOf(files.size()));
        OutputStream out = ctx.outputStream();
        Path tmpDir = resolveTmpDir();
        var fromMillis = LogExportDates.startMillis(from);
        var toMillis = LogExportDates.endExclusiveMillis(to);
        List<Iterator<LogEvent>> inputs = new ArrayList<>(files.size());
        for (var ref : files) {
            inputs.add(LogEventReader.open(ref, tmpDir));
        }
        var merged = LogEventMerger.mergeSequential(inputs);
        var filtered = LogEventMerger.filterRange(merged, fromMillis, toMillis);
        var ordered = LogEventMerger.reorder(filtered, LogEventMerger.REORDER_WINDOW_MS,
                LogEventMerger.MAX_BUFFERED_EVENTS);
        try {
            while (ordered.hasNext()) {
                var event = ordered.next();
                try {
                    event.writeTo(out, null);
                } finally {
                    event.close();
                }
            }
            out.flush();
            ctx.setHandled(true);
        } finally {
            closeAll(inputs);
        }
    }

    protected LogExportTokenPayload consumeToken(String token, Context ctx) {
        if (StringUtils.isEmpty(token)) {
            throw new NotAllowedException("缺少拉流令牌");
        }
        var key = CacheKey.LOG_FILE_EXPORT_TOKEN + token;
        var raw = cacheService.getAndRemove(key);
        LogExportTokenPayload payload = JsonUtils.deserialize(raw, LogExportTokenPayload.class);
        if (payload == null) {
            log.warn("[日志导出] 内部拉流令牌无效或已使用，key={}", key);
            throw new NotAllowedException("拉流令牌无效或已过期");
        }
        if (payload.getExpireAt() != null && System.currentTimeMillis() > payload.getExpireAt()) {
            log.warn("[日志导出] 内部拉流令牌已过期，taskId={}", payload.getTaskId());
            throw new NotAllowedException("拉流令牌已过期");
        }
        if (!locatorNodeId().equals(payload.getNodeId())) {
            log.warn("[日志导出] 内部拉流令牌节点不匹配，期望={}，实际={}", locatorNodeId(), payload.getNodeId());
            throw new NotAllowedException("拉流令牌与当前节点不匹配");
        }
        var currentIp = resolveClientIp(ctx);
        if (StringUtils.isNotEmpty(payload.getIp()) && !payload.getIp().equals(currentIp)) {
            log.warn("[日志导出] 内部拉流令牌来源IP不一致，taskId={}，签发={}，当前={}",
                    payload.getTaskId(), payload.getIp(), currentIp);
            throw new NotAllowedException("拉流令牌来源IP不一致");
        }
        return payload;
    }

    /**
     * 当前节点ID（子类或单测可覆写）
     */
    protected String locatorNodeId() {
        return com.openloom.core.utils.ClusterUtils.getNodeId();
    }

    /**
     * 当前请求来源IP（子类或单测可覆写）
     */
    protected String resolveClientIp(Context ctx) {
        return IpUtils.getIp(ctx);
    }

    /**
     * 导出临时目录
     *
     * @return 临时目录
     */
    protected Path resolveTmpDir() {
        var dir = properties.getTmpDir();
        if (StringUtils.isEmpty(dir)) {
            return Path.of(System.getProperty("java.io.tmpdir"));
        }
        return Path.of(dir);
    }

    private static void closeAll(List<Iterator<LogEvent>> inputs) {
        for (var input : inputs) {
            if (input instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
