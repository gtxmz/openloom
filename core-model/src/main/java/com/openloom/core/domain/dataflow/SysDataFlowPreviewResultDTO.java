package com.openloom.core.domain.dataflow;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 数据流节点预览结果：列结构 + 少量样例行 + 缺失变量回告。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowPreviewResultDTO {
    /**
     * 列结构
     */
    private List<PreviewColumn> columns;
    /**
     * 样例行（列名 → 值，保持列序）
     */
    private List<Map<String, Object>> rows;
    /**
     * 预览耗时（毫秒）
     */
    private long durationMs;
    /**
     * 模板中缺失的变量表达式（预览口径下按 NULL 绑定）
     */
    private List<String> missingVars;
    /**
     * 节点执行失败信息（成功时为空）
     */
    private String errorMessage;
    /**
     * 原始响应体（API 读取节点预览时回传，超出上限已截断）
     */
    private String rawBody;
    /**
     * JSONPath 提取结果 JSON 文本（API 读取节点预览时回传，超出上限已截断）
     */
    private String extractedJson;

    /**
     * 预览列结构
     *
     * @param name         列名
     * @param kind         平台语义列类型
     * @param physicalType 原始物理类型名（可空）
     */
    public record PreviewColumn(String name, String kind, String physicalType) {
    }
}
