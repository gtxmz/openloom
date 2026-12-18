package com.openloom.core.domain.schema;

import lombok.Data;

import java.util.List;

/**
 * 单条表结构差异项（实体定义 vs 数据库实际结构）
 * <p>{@code key} 是结构指纹：前端勾选后回传 key，后端重新扫描后按 key 匹配再取 SQL 执行，
 * 结构未变时稳定、结构一变即失配，避免执行过期快照里的 SQL</p>
 */
@Data
public class SchemaDiffItemDTO {
    /**
     * 结构指纹（category|kind|objectName|declared|actual）
     */
    private String key;
    /**
     * 差异对象类别：TABLE/COLUMN/INDEX/PRIMARY_KEY/TABLE_COMMENT
     */
    private String category;
    /**
     * 差异类型：MISSING/ORPHAN/TYPE_MISMATCH/NULLABLE_MISMATCH/MISMATCH/EXTRA/UNVERIFIABLE
     */
    private String kind;
    /**
     * 对象名：列名/索引名/主键列清单/表名
     */
    private String objectName;
    /**
     * 实体声明值，无声明时为 null
     */
    private String declared;
    /**
     * 数据库实际值，库中缺失时为 null
     */
    private String actual;
    /**
     * 差异说明
     */
    private List<String> messages;
    /**
     * 已核对的待执行 SQL（空列表=不可执行）
     */
    private List<String> sqls;
    /**
     * 未经核对的 SQL（读不到数据库现状时给出，不可执行）
     */
    private List<String> unverifiedSqls;
    /**
     * 是否破坏性变更（删列/删索引/索引重建）
     */
    private boolean destructive;
    /**
     * 是否可执行（sqls 非空）
     */
    private boolean executable;
    /**
     * 执行提示（风险与前置条件）
     */
    private String hint;
}
