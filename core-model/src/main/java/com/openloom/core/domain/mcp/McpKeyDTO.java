package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * MCP 密钥展示 DTO：列表与编辑回显共用，密钥只展示掩码，明文仅在新建响应中返回一次
 */
@Data
public class McpKeyDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 密钥名称
     */
    private String name;
    /**
     * 密钥掩码（保留前4后4，过短则全星）
     */
    @ColumnIgnore
    private String maskedKey;
    /**
     * 归属账号ID
     */
    private Long userId;
    /**
     * 归属账号展示名（账号(姓名)，非库字段）
     */
    @ColumnIgnore
    private String user;
    /**
     * 已授权服务数（非库字段）
     */
    @ColumnIgnore
    private Integer serverCount;
    /**
     * 已授权工具数（非库字段）
     */
    @ColumnIgnore
    private Integer toolCount;
    /**
     * 已授权工具ID清单（仅详情回显，非库字段）
     */
    @ColumnIgnore
    private List<Long> toolIds;
    /**
     * 授权明细（"服务名 / 工具名"，列表悬浮展示，非库字段）
     */
    @ColumnIgnore
    private List<String> grants;
    /**
     * 允许访问的IP列表（空=不限）
     */
    private List<String> allowedIpList;
    /**
     * 过期时间（空=长期有效）
     */
    private LocalDateTime overdueTime;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 备注
     */
    private String remark;
    /**
     * 创建时间
     */
    private LocalDateTime createTime;
    /**
     * 最近调用时间（取自调用日志，非库字段）
     */
    @ColumnIgnore
    private LocalDateTime lastCallTime;
}