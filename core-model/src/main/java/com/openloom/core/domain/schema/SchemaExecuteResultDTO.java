package com.openloom.core.domain.schema;

import lombok.Data;

import java.util.List;

/**
 * 表结构差异执行结果（逐条 SQL 回传，失败即停）
 */
@Data
public class SchemaExecuteResultDTO {
    /**
     * 数据源名称
     */
    private String dsName;
    /**
     * 物理表名
     */
    private String tableName;
    /**
     * 是否全部成功（无失败项且无未执行项）
     */
    private boolean success;
    /**
     * 已执行的 SQL（含成功与失败项）
     */
    private List<SchemaExecutedItemDTO> executed;
    /**
     * 被跳过的差异项
     */
    private List<SchemaSkippedItemDTO> skipped;
    /**
     * 失败的那条 SQL（失败即停，无失败时为 null）
     */
    private SchemaExecutedItemDTO failed;
    /**
     * 因失败而未执行的差异项 key
     */
    private List<String> remainingKeys;
    /**
     * 本次执行耗时（毫秒）
     */
    private long costMs;
}
