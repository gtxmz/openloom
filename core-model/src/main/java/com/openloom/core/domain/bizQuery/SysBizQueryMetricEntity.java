package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryMetricEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 业务查询监控计数（5 分钟时间桶聚合）：每次调用累加计数，由定时任务刷盘。
 * <p>不继承 CompEntity：刷盘发生在定时线程（无登录上下文），基类的租户/审计字段自动填充会直接抛错；
 * compId 由调用现场写入、查询侧显式过滤，沿用 sys_monitor_sample 的既有例外。
 * 主键同样不会被拦截器补齐，入库前必须手工 setId(IdUtils.getId())。</p>
 * <p>唯一键 (compId, nodeId, modelId, scene, scriptId, scriptVersion, bucketStart) 保证并发刷盘只累加不重复建行。</p>
 * <p>nodeId 使每个节点只写自己的行：直方图与最大耗时无法用数据库原子累加，若多节点共写一行会互相覆盖；
 * 分行后同一行只有本节点的刷盘线程写入，读改写不再冲突，查询汇总时再按模型/场景/脚本/版本合并多行。</p>
 */
@Data
@Table(value = "sys_biz_query_metric", comment = "业务查询监控计数表（5分钟桶聚合）")
@TableIndex(name = "uk_bqm_bucket",
        fields = {"compId", "nodeId", "modelId", "scene", "scriptId", "scriptVersion", "bucketStart"}, unique = true,
        comment = "同租户+节点+模型+场景+脚本+版本的5分钟桶唯一")
@TableIndex(name = "idx_bqm_comp_bucket", fields = {"compId", "bucketStart"}, comment = "按租户+时间窗汇总与过期清理")
@EasyAlias("bizQueryMetric")
@EntityFileProxy
@FieldNameConstants
public class SysBizQueryMetricEntity implements ProxyEntityAvailable<SysBizQueryMetricEntity, SysBizQueryMetricEntityProxy> {
    /**
     * 表的主键，雪花id
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 租户ID（写入时取自调用现场，查询显式过滤）
     */
    @Column(comment = "租户ID")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "租户ID")
    private Long compId;
    /**
     * 节点ID（workerId）：多节点各写各的行，避免直方图与最大耗时的读改写互相覆盖
     */
    @Column(comment = "节点ID（workerId）")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "节点ID（workerId）")
    private Integer nodeId;
    /**
     * 数据模型ID
     */
    @Column(comment = "数据模型ID")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据模型ID")
    private Long modelId;
    /**
     * 读场景
     */
    @Column(comment = "读场景", length = 20)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "读场景")
    private String scene;
    /**
     * 脚本ID
     */
    @Column(comment = "脚本ID")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "脚本ID")
    private Long scriptId;
    /**
     * 脚本版本号
     */
    @Column(comment = "脚本版本号")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "脚本版本号")
    private Integer scriptVersion;
    /**
     * 桶起点（5 分钟对齐）
     */
    @Column(comment = "桶起点（5分钟对齐）")
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "桶起点（5分钟对齐）")
    private LocalDateTime bucketStart;
    /**
     * 调用次数
     */
    @Column(comment = "调用次数")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "调用次数")
    private Long calls;
    /**
     * 失败次数
     */
    @Column(comment = "失败次数")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "失败次数")
    private Long failures;
    /**
     * 超时次数
     */
    @Column(comment = "超时次数")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "超时次数")
    private Long timeouts;
    /**
     * 慢查询次数
     */
    @Column(comment = "慢查询次数")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "慢查询次数")
    private Long slowCalls;
    /**
     * 内存分页触顶次数
     */
    @Column(comment = "内存分页触顶次数")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "内存分页触顶次数")
    private Long overflowCalls;
    /**
     * 耗时总和（毫秒）
     */
    @Column(comment = "耗时总和（毫秒）")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "耗时总和（毫秒）")
    private Long sumMs;
    /**
     * 最大耗时（毫秒）
     */
    @Column(comment = "最大耗时（毫秒）")
    @TableColumn(kind = DynamicColumnKind.ID, comment = "最大耗时（毫秒）")
    private Long maxMs;
    /**
     * 耗时直方图（逗号分隔的 12 段计数，用于 P95）
     */
    @Column(comment = "耗时直方图（逗号分隔的12段计数）", length = 1000)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "耗时直方图（逗号分隔的12段计数）")
    private String costHistogram;
    /**
     * 最近刷盘时间（手工维护）
     */
    @Column(comment = "最近刷盘时间")
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最近刷盘时间")
    private LocalDateTime updateTime;
}
