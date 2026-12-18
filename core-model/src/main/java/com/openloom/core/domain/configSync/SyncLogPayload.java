package com.openloom.core.domain.configSync;

import com.openloom.common.utils.JsonUtils;
import lombok.Getter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同步记录的结果摘要：把各动作的执行结果折算成汇总计数与明细 JSON。
 * <p>
 * 明细以 JSON 字符串落库（LONG_TEXT）：单次全量同步可能上万行，逐行截断到 {@link #MAX_DETAIL_ROWS}，
 * 超出部分只在计数中体现并标记 {@code truncated}，避免单行膨胀到 MB 级。
 */
@Getter
public final class SyncLogPayload {
    /**
     * 明细最多保留的行数
     */
    public static final int MAX_DETAIL_ROWS = 2000;
    /**
     * 提示项最多保留的条数
     */
    public static final int MAX_WARNINGS = 200;
    /**
     * 结果说明最大长度（与实体列宽一致）
     */
    public static final int MAX_MESSAGE = 1000;

    /**
     * 是否成功
     */
    private boolean success;
    /**
     * 结果摘要或失败原因
     */
    private String message;
    /**
     * 对象行数
     */
    private int objectCount;
    /**
     * 新增行数
     */
    private int createdCount;
    /**
     * 更新行数
     */
    private int updatedCount;
    /**
     * 删除行数
     */
    private int deletedCount;
    /**
     * 失败行数
     */
    private int failedCount;
    /**
     * 明细 JSON
     */
    private String detail;
    /**
     * 提示项 JSON
     */
    private String warnings;

    private SyncLogPayload() {
    }

    /**
     * 汇总同步执行结果（在线同步、接收同步、离线包应用共用）
     *
     * @param result 执行结果
     * @return 结果摘要
     */
    public static SyncLogPayload ofApply(SyncApplyResult result) {
        return ofApply(result, null);
    }

    /**
     * 汇总同步执行结果（离线包应用额外记下包文件名）
     *
     * @param result   执行结果
     * @param fileName 离线包文件名，在线同步与接收同步传 null
     * @return 结果摘要
     */
    public static SyncLogPayload ofApply(SyncApplyResult result, String fileName) {
        var payload = new SyncLogPayload();
        payload.success = result.isSuccess();
        var items = result.getItems() == null ? List.<SyncPreviewItem>of() : result.getItems();
        for (var item : items) {
            var status = item == null ? null : item.getStatus();
            if (status == null) {
                continue;
            }
            switch (status) {
                case CREATE -> payload.createdCount++;
                case UPDATE -> payload.updatedCount++;
                case DELETE -> payload.deletedCount++;
                // 阻断行即为本次失败原因：预检已拦截，执行阶段出现即整包失败
                case CONFLICT, MISSING_DEPENDENCY, MISSING_DICT -> payload.failedCount++;
                default -> {
                    // SAME 为相同跳过，不计入任何计数
                }
            }
        }
        payload.objectCount = items.size();
        payload.message = truncate(result.isSuccess()
                ? result.getMessage() : withBlockReasons(result.getMessage(), items), MAX_MESSAGE);
        var detail = new LinkedHashMap<String, Object>();
        if (fileName != null) {
            detail.put("fileName", fileName);
        }
        detail.put("items", limit(items, MAX_DETAIL_ROWS));
        detail.put("truncated", items.size() > MAX_DETAIL_ROWS);
        payload.detail = JsonUtils.serialize(detail);
        payload.warnings = warningsJson(result.getWarnings());
        return payload;
    }

    /**
     * 汇总导出结果
     *
     * @param result 导出结果
     * @return 结果摘要
     */
    public static SyncLogPayload ofExport(SyncExportResult result) {
        var payload = new SyncLogPayload();
        payload.success = true;
        payload.message = truncate(result.getMessage(), MAX_MESSAGE);
        payload.objectCount = result.getObjectCount();
        var detail = new LinkedHashMap<String, Object>();
        detail.put("fileName", result.getFileName());
        detail.put("objectCount", result.getObjectCount());
        detail.put("objects", result.getObjects());
        payload.detail = JsonUtils.serialize(detail);
        return payload;
    }

    /**
     * 汇总初始化清零结果
     *
     * @param result 清零结果
     * @return 结果摘要
     */
    public static SyncLogPayload ofBootstrap(SyncBootstrapResult result) {
        var payload = new SyncLogPayload();
        payload.success = result.isSuccess();
        payload.message = truncate(result.getMessage(), MAX_MESSAGE);
        var items = result.getItems() == null ? List.<SyncBootstrapItem>of() : result.getItems();
        payload.objectCount = items.size();
        var detail = new LinkedHashMap<String, Object>();
        detail.put("items", limit(items, MAX_DETAIL_ROWS));
        detail.put("totalRows", result.getTotalRows());
        payload.detail = JsonUtils.serialize(detail);
        return payload;
    }

    /**
     * 汇总异常：动作未执行到底（令牌失效、认证失败、落库异常等）
     *
     * @param error 异常
     * @return 结果摘要
     */
    public static SyncLogPayload ofFailure(Throwable error) {
        var payload = new SyncLogPayload();
        payload.success = false;
        var text = error == null ? null : error.getMessage();
        if (text == null || text.isBlank()) {
            text = error == null ? "执行失败" : error.getClass().getSimpleName();
        }
        payload.message = truncate(text, MAX_MESSAGE);
        return payload;
    }

    /**
     * 截断明细行
     *
     * @param items 全量行
     * @param max   最多保留行数
     * @param <T>   行类型
     * @return 截断后的行
     */
    private static <T> List<T> limit(List<T> items, int max) {
        return items.size() > max ? items.subList(0, max) : items;
    }

    /**
     * 失败时把前几条阻断说明拼到结果说明后面（明细里保留全量，说明里给一眼可见的原因）
     *
     * @param message 结果说明
     * @param items   逐行结论
     * @return 带阻断原因的结果说明
     */
    private static String withBlockReasons(String message, List<SyncPreviewItem> items) {
        var reasons = new ArrayList<String>();
        for (var item : items) {
            if (reasons.size() >= 3) {
                break;
            }
            if (item == null || item.getStatus() == null || !item.getStatus().isBlocking()
                    || item.getMessage() == null || item.getMessage().isBlank()) {
                continue;
            }
            reasons.add(item.getMessage());
        }
        if (reasons.isEmpty()) {
            return message;
        }
        var suffix = "阻断原因：" + String.join("；", reasons);
        return message == null || message.isBlank() ? suffix : message + "；" + suffix;
    }

    /**
     * 提示项转 JSON（空集合返回 null，不写空数组）
     *
     * @param warnings 提示项
     * @return JSON 字符串
     */
    private static String warningsJson(List<String> warnings) {
        if (warnings == null || warnings.isEmpty()) {
            return null;
        }
        return JsonUtils.serialize(limit(warnings, MAX_WARNINGS));
    }

    /**
     * 按列宽截断文本
     *
     * @param text 原文
     * @param max  最大长度
     * @return 截断结果
     */
    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}
