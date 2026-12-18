package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 业务数据导出请求（R7，GET 直下通道）。
 * <p>filters/orders/params 以 JSON 串传入（GET 查询串不便表达嵌套结构），由服务端解析；
 * keyword 仅透传给脚本/钩子，模型直查不消费（与列表页一致：检索条件由 filters 承担）。</p>
 */
@Data
public class BizDataExportQuery {
    /**
     * 数据模型ID（必填；planId 非空时以方案归属模型为准）
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 列表查询方案ID（为空固定走模型直查）
     */
    private Long planId;
    /**
     * 导出字段键清单（逗号分隔；为空导出全部可见字段，id 除外）
     */
    private String columns;
    /**
     * 筛选条件（JSON 数组串，元素结构同筛选条件）
     */
    private String filters;
    /**
     * 排序条件（JSON 数组串，元素结构同排序条件）
     */
    private String orders;
    /**
     * 查询参数值（JSON 对象串，键为方案参数名）
     */
    private String params;
    /**
     * 关键字（仅脚本/钩子方式可消费）
     */
    private String keyword;
    /**
     * 平台注入条件（JSON 数组串，关联列表导出由平台下发；与列表口径一致：同字段覆盖、脚本不可绕过）
     */
    private String injectedFilters;
    /**
     * 本次导出的行数上限（视图侧配置，取自导出设置；为空按方案 maxRows 或平台硬上限）
     */
    private Integer maxRows;
    /**
     * 站点根地址（协议 + 域名 + 端口 + 上下文路径，服务端在发起导出时填入）。
     * <p>异步导出线程没有请求上下文，附件超链接必须在此固化；前端传值一律被覆盖。</p>
     */
    private String baseUrl;
}
