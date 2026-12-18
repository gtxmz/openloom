package com.openloom.core.domain.schema;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 表结构差异执行请求
 * <p>只传差异项 key，不传 SQL：后端按 (dsName, tableName) 重新扫描后按 key 匹配再执行，天然幂等</p>
 */
@Data
public class SchemaExecuteDTO {
    /**
     * 数据源名称：master / log
     */
    @NotNull(message = "数据源不能为空")
    private String dsName;
    /**
     * 物理表名
     */
    @NotNull(message = "表名不能为空")
    private String tableName;
    /**
     * 勾选的差异项结构指纹
     */
    @NotEmpty(message = "请选择要执行的差异项")
    private List<String> itemKeys;
    /**
     * 是否已确认执行破坏性变更（删列/删索引/索引重建）
     */
    private Boolean confirmDestructive;
}
