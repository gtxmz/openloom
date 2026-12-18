package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.bizDesign.proxy.SysBizViewRefEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import com.openloom.core.kernel.base.Entity;

/**
 * 业务视图引用信号（数据模型/模型字段被哪些视图引用的反向索引，视图保存时由 schema/overrides 解析派生）
 * <p>四条设计前提，改动本表前请先确认它们仍然成立：</p>
 * <ol>
 * <li><b>纯派生数据，可随时全量重建</b>：真源是 {@code sys_biz_view} 的 schema/overrides，本表只是它的倒排。
 * 重建按 viewId 物理删再批量插，不需要迁移脚本，也不需要担心历史行格式不兼容。</li>
 * <li><b>不继承 Entity，故没有 deleted 列，{@code db.deletable()} 发的是真 DELETE</b>：
 * 派生表用逻辑删除只会让「全量重建先清空整表」失效——被标记删除的行既不会被再次扫到，
 * 又永远留在表里，行数随每次重建单调增长。</li>
 * <li><b>刻意不加唯一约束</b>：重建持的是 {@code BIZ_VIEW_REF_REBUILD} 锁，与视图保存持的
 * {@code BIZ_DESIGN_VIEW_EDIT} 不互斥，两者交错时「先删后插」会产生重复行。重复行对派生表无害
 * （查询按 viewId 分组后用集合语义，下次重建自愈），而唯一约束会把这种良性交错变成用户保存视图时的硬失败。
 * 另一层原因是 MySQL 的 CI collation 会让 {@code amount} 与 {@code Amount} 在唯一键上相撞，
 * 而 {@link RefSignalScanner} 用的是大小写敏感的 {@code HashSet}，两个口径必须一致。</li>
 * <li><b>只存视图侧事实，模型侧集合实时算</b>：本表记录「视图里出现过哪些模型ID/字段ID/字段名」，
 * 不记录「某模型有哪些字段」。因此模型字段的新增/删除/改名不会让本表变脏，
 * 查询时把实时算出的字段ID/字段名集合与本表信号求交即可。</li>
 * </ol>
 */
@Data
@Table(value = "sys_biz_view_ref", comment = "业务视图引用信号（派生数据，视图保存时重建）")
@TableIndex(name = "idx_biz_view_ref_view", fields = {"viewId"}, comment = "支撑重建时按视图物理删除")
@TableIndex(name = "idx_biz_view_ref_lookup", fields = {"refKind", "refValue"}, comment = "按信号反查视图的主查询路径，与查询谓词 ref_kind = ? AND ref_value IN (...) 完全对齐")
@EasyAlias("bizViewRef")
@EntityFileProxy
@FieldNameConstants
public class SysBizViewRefEntity implements ProxyEntityAvailable<SysBizViewRefEntity, SysBizViewRefEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收会丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "视图ID")
    private Long viewId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            comment = "信号类型：MODEL_ID组件绑定的模型ID/FIELD_ID组件绑定的模型字段ID/FIELD_KEY视图中出现的字段名")
    private String refKind;

    @TableColumn(kind = DynamicColumnKind.STRING, length = MAX_VALUE_LENGTH, notNull = BoolDefault.TRUE,
            comment = "信号值（模型ID/字段ID/字段名，超长信号写入时丢弃）")
    private String refValue;

    @TableColumn(kind = DynamicColumnKind.INT,
            comment = "信号来源版本号：主表当前内容=view.version，版本表快照=该快照版本号；null=升级前旧行，启动自愈时全量重建回填")
    private Integer viewVersion;

    @Column(comment = "创建时间（本行信号的重建时间）", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime createTime;

    /**
     * 信号类型：组件直接绑定的数据模型ID
     */
    public static final String KIND_MODEL_ID = "MODEL_ID";
    /**
     * 信号类型：组件直接绑定的模型字段ID
     */
    public static final String KIND_FIELD_ID = "FIELD_ID";
    /**
     * 信号类型：视图中出现的字段名（可信度最低，需人工复核）
     */
    public static final String KIND_FIELD_KEY = "FIELD_KEY";

    /**
     * 信号值最大长度，与 {@code refValue} 的 varchar 宽度同源
     * <p>放在实体上而不是扫描器里：这是列宽约束而非扫描策略，两处各写一个常量迟早会漂移，
     * 漂移后的表现是超长信号写入时报列宽溢出，让整个视图保存失败</p>
     */
    public static final int MAX_VALUE_LENGTH = 64;
}
