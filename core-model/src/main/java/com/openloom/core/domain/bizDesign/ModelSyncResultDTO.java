package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 「同步到数据库」执行结果
 * <p>表不存在时建表并自动创建配置的索引；表已存在时增补缺失列、并自动执行无损的字符串列扩容
 * （声明容量大于物理容量），缩减/类型变更与索引的比对结论及待执行 SQL 均只输出、交由管理员人工评估
 * （改型/改索引都可能长时间锁表）。</p>
 */
@Data
public class ModelSyncResultDTO {
    /**
     * 物理表名
     */
    private String tableName;
    /**
     * 本次是否新建了物理表
     */
    private boolean tableCreated;
    /**
     * 表已存在时本次实际新增的列名（未变化的列不列出）
     */
    private List<String> addedColumns = new ArrayList<>();
    /**
     * 本次已自动执行扩容的列名（字符串容量扩大：varchar 变长、或声明超方言上限降级长文本；按列声明顺序排列）
     * <p>容量扩大可证明无损（不会截断数据），同步时直接执行；逐列执行失败的列不在此清单，其说明与待执行 SQL 见对应消息与 {@link #columnSqls}</p>
     */
    private List<String> expandedColumns = new ArrayList<>();
    /**
     * 本次已自动收紧为 NOT NULL 的列名（模型字段必填、数据库列可空；存在空值的列已跳过，原因见 {@link #columnMessages}）
     */
    private List<String> notNullColumns = new ArrayList<>();
    /**
     * 需管理员手工执行的列改型 SQL（表已存在且物理列类型与模型声明不一致时给出，按列声明顺序排列）
     * <p>已与数据库现状核对过；此处为缩减/类型变更类改型（字符串扩容已自动执行，自动执行失败的列也会留在这里），
     * 改型可能丢数据，执行前须自行确认数据可迁移</p>
     */
    private List<String> columnSqls = new ArrayList<>();
    /**
     * 列类型比对结论（类型不一致、无法自动比对的列、读取列元数据失败降级说明）
     */
    private List<String> columnMessages = new ArrayList<>();
    /**
     * 需管理员手工执行的索引 SQL（仅表已存在时给出，按执行顺序排列）
     * <p>已与数据库现状核对过：执行前可确认索引确实缺失或定义确实不一致</p>
     */
    private List<String> indexSqls = new ArrayList<>();
    /**
     * 未经核对的索引 SQL（读不到数据库索引清单时给出，如方言不支持索引元数据查询）
     * <p>其中的索引可能早已存在，必须与 {@link #indexSqls} 分区展示，不能合并成一个「待执行」清单</p>
     */
    private List<String> unverifiedIndexSqls = new ArrayList<>();
    /**
     * 索引比对结论（缺少的索引、与配置不一致的索引、配置外的数据库索引）
     */
    private List<String> indexMessages = new ArrayList<>();
    /**
     * 其他提示（方言不支持、建表时索引创建失败等）
     */
    private List<String> messages = new ArrayList<>();
}
