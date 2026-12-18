package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 当前默认数据源的索引能力（供前端在索引配置界面说明「判定依据来自哪个数据库」）
 * <p>纯静态事实，取自方言能力表，不查库。前端没有方言概念，索引可行性全部由后端判定，
 * 下发本 DTO 只为让管理员看见结论的依据，以及上限数值的可信程度。</p>
 */
@Data
public class DialectIndexCapabilityDTO {
    /**
     * 方言枚举名（如 MYSQL/ORACLE）；默认数据源的数据库类型无法识别时为 null
     */
    private String dialect;
    /**
     * 方言展示名（如 MySQL/达梦）；无法识别时为「未识别」
     */
    private String dialectName;
    /**
     * 该方言是否支持通用二级索引语法（ClickHouse/TDengine 为 false，其索引配置一律拦下）
     */
    private Boolean indexSupported;
    /**
     * 是否能读到数据库当前的索引清单（false 时索引比对降级为「无法核对」，SQL 交管理员人工确认）
     */
    private Boolean metadataQueryable;
    /**
     * 单个索引键的字节数上限；为 null 表示不做长度判定（该方言无公开文档值，或本就不支持建索引）
     */
    private Integer maxIndexKeyBytes;
    /**
     * 上限是否在建索引时被数据库强制校验：true 表示超限必然失败、配置期直接拦；
     * false 表示上限取自厂商文档且随版本/页大小/字符集变化，超限只警告不拦
     */
    private Boolean ddlTimeEnforced;
    /**
     * 字符串列每字符按多少字节估算（保守取该方言常用宽字符集的最大值，不查库中实际字符集）
     */
    private Integer bytesPerChar;
    /**
     * 能力说明：数值来源、随什么变化、估算口径的偏差方向，原样展示给管理员
     */
    private String note;
}
