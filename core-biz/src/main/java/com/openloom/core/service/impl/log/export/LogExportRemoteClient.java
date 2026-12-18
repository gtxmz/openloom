package com.openloom.core.service.impl.log.export;

import com.openloom.common.exception.BusinessException;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.noear.solon.annotation.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * 集群日志导出远端客户端：流式 GET 拉取目标节点事件流。
 */
@Component
public class LogExportRemoteClient {
    /**
     * 内部令牌请求头
     */
    public static final String TOKEN_HEADER = "X-Log-Export-Token";
    /**
     * 响应头：候选文件解压后总字节
     */
    public static final String TOTAL_BYTES_HEADER = "X-Log-Export-Total-Bytes";
    /**
     * 响应头：节点ID
     */
    public static final String NODE_ID_HEADER = "X-Log-Export-Node-Id";
    /**
     * 响应头：候选文件数
     */
    public static final String FILE_COUNT_HEADER = "X-Log-Export-File-Count";

    private final OkHttpClient client;

    public LogExportRemoteClient() {
        this(new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build());
    }

    public LogExportRemoteClient(OkHttpClient client) {
        this.client = client;
    }

    /**
     * 远端流句柄：持有 Call/Response/body，关闭或取消时释放连接
     */
    public static final class RemoteStream implements AutoCloseable {
        private final Call call;
        private final okhttp3.Response response;
        private final InputStream body;
        private final long totalBytes;
        private final int fileCount;

        RemoteStream(Call call, okhttp3.Response response, InputStream body, long totalBytes, int fileCount) {
            this.call = call;
            this.response = response;
            this.body = body;
            this.totalBytes = totalBytes;
            this.fileCount = fileCount;
        }

        public InputStream body() {
            return body;
        }

        public long totalBytes() {
            return totalBytes;
        }

        public int fileCount() {
            return fileCount;
        }

        /**
         * 取消调用（用于其他节点失败时中止全部流）
         */
        public void cancel() {
            call.cancel();
            close();
        }

        @Override
        public void close() {
            try {
                body.close();
            } catch (IOException ignored) {
            }
            response.close();
        }
    }

    /**
     * 打开远端节点日志事件流
     *
     * @param nodeId   目标节点ID（错误提示用）
     * @param baseUrl  目标节点对外地址
     * @param token    一次性拉流令牌
     * @param dateFrom 起始日期
     * @param dateTo   结束日期
     * @return 远端流句柄
     */
    public RemoteStream openStream(String nodeId, String baseUrl, String token, String dateFrom, String dateTo) {
        var base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        var url = base + "/internal/logExport/stream?dateFrom=" + dateFrom + "&dateTo=" + dateTo;
        var request = new Request.Builder()
                .url(url)
                .header(TOKEN_HEADER, token)
                .get()
                .build();
        Call call = client.newCall(request);
        okhttp3.Response response;
        try {
            response = call.execute();
        } catch (IOException e) {
            call.cancel();
            throw new BusinessException("节点[" + nodeId + "]拉取日志失败：" + e.getMessage());
        }
        if (!response.isSuccessful()) {
            String message = "";
            try {
                var text = response.body() == null ? "" : response.body().string();
                message = text.length() > 200 ? text.substring(0, 200) : text;
            } catch (IOException ignored) {
            }
            response.close();
            call.cancel();
            throw new BusinessException("节点[" + nodeId + "]拉取日志失败：HTTP " + response.code()
                    + (message.isBlank() ? "" : "，" + message));
        }
        var body = response.body();
        if (body == null) {
            response.close();
            call.cancel();
            throw new BusinessException("节点[" + nodeId + "]拉取日志失败：响应体为空");
        }
        var nodeHeader = response.header(NODE_ID_HEADER);
        if (nodeHeader != null && !nodeHeader.equals(nodeId)) {
            body.close();
            response.close();
            call.cancel();
            throw new BusinessException("节点[" + nodeId + "]拉取日志失败：响应节点标识不一致（" + nodeHeader + "）");
        }
        var totalHeader = response.header(TOTAL_BYTES_HEADER);
        long totalBytes;
        try {
            totalBytes = totalHeader == null ? body.contentLength() : Long.parseLong(totalHeader);
        } catch (NumberFormatException e) {
            body.close();
            response.close();
            call.cancel();
            throw new BusinessException("节点[" + nodeId + "]拉取日志失败：总字节响应头非法");
        }
        int count = 0;
        var countHeader = response.header(FILE_COUNT_HEADER);
        if (countHeader != null) {
            try {
                count = Integer.parseInt(countHeader);
            } catch (NumberFormatException ignored) {
            }
        }
        return new RemoteStream(call, response, body.source().inputStream(), totalBytes, count);
    }
}
