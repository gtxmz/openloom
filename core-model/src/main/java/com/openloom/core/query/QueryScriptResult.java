package com.openloom.core.query;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 查询脚本执行结果。
 */
@Data
public class QueryScriptResult {
    /**
     * 数据行（已按声明列投影）
     */
    private List<Map<String, Object>> rows = List.of();
    /**
     * 总数（分页场景；内存分页为实际行数，服务端分页取脚本返回值）
     */
    private Long total;
    /**
     * 总数语义：EXACT/ESTIMATED/UNKNOWN
     */
    private String totalMode;
    /**
     * 聚合结果（聚合脚本返回的标量/对象；非聚合场景为 null）
     */
    private Map<String, Object> aggregate;
    /**
     * 告警（列裁剪、声明列缺失等）
     */
    private List<String> warnings = List.of();
    /**
     * 脚本执行耗时（毫秒）
     */
    private long costMs;
    /**
     * 脚本版本号（执行时生效的版本）
     */
    private Integer scriptVersion;
}
