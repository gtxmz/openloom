package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 单条结构差异项（模型定义 vs 数据库实际结构）
 * <p>只读展示用：sqls/unverifiedSqls/suggestedSql 仅提供给管理员评估，接口本身不执行任何 DDL</p>
 */
@Data
public class StructureDiffItemDTO {
    /**
     * 差异类别
     */
    private ModelDiffKind kind;
    /**
     * 分组标识（COLUMN/INDEX/VIEW/TABLE），由 kind 推导，前端按此分组展示
     */
    private String category;
    /**
     * 对象名：列名/索引名/视图名；表不存在时为表名
     */
    private String objectName;
    /**
     * 模型定义文本（声明类型、索引定义、视图 SELECT 等），无对应定义时为 null
     */
    private String declared;
    /**
     * 数据库实际文本（实际类型、实际索引定义、上次生效的视图 SELECT 等），数据库中不存在时为 null
     */
    private String actual;
    /**
     * 差异说明（与「同步到数据库」结果弹窗同文案）
     */
    private List<String> messages;
    /**
     * 已核对的待执行 SQL（需管理员评估后手工执行）
     */
    private List<String> sqls;
    /**
     * 未经核对的待执行 SQL（读不到数据库现状时给出，执行前必须先确认对象是否已存在）
     */
    private List<String> unverifiedSqls;
    /**
     * 建议执行 SQL（如库中多出的索引删除语句，只提示不进入待执行清单）
     */
    private String suggestedSql;
    /**
     * 是否计入「需要同步」红点判定（索引差异目前不计入）
     */
    private boolean affectsNeedSync;
    /**
     * 处理建议
     */
    private String hint;
}
