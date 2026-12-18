package com.openloom.core.domain.bizDesign;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.bizDesign.proxy.SysBizWorkflowRefEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import com.openloom.core.kernel.base.Entity;

/**
 * 业务工作流引用信号（数据模型/模型字段被哪些工作流引用的反向索引，工作流保存/发布/编辑版本时重建派生）
 * <p>与 {@link SysBizViewRefEntity} 对称的派生表，工作流侧把「主表草稿 + 全部发布版本快照」的信号落表后，
 * 引用查询只需索引反查而不再实时解析版本 JSON——版本数再多查询耗时也与版本数无关。</p>
 * <p>设计前提与视图反向表相同（纯派生可随时全量重建、不继承 Entity 真删、刻意不加唯一约束、
 * 只存工作流侧事实），另有本表特有的一条：</p>
 * <p><b>EXPRESSION 档存标识符 token 而非表达式原文</b>：条件表达式的词边界匹配发生在重建期——
 * 扫描时把表达式中全部标识符 token 逐个落行（token 集合精确等价于
 * {@link FlowRefScanner#expressionReferences} 会命中的字段名集合），查询侧即可与其他档一样用
 * {@code ref_kind + ref_value IN} 过滤，无需把长文本捞回内存重新匹配。</p>
 */
@Data
@Table(value = "sys_biz_workflow_ref", comment = "业务工作流引用信号（派生数据，工作流保存/发布/编辑版本时重建）")
@TableIndex(name = "idx_biz_workflow_ref_wf", fields = {"workflowId"}, comment = "支撑重建时按工作流物理删除")
@TableIndex(name = "idx_biz_workflow_ref_lookup", fields = {"refKind", "refValue"}, comment = "按信号反查工作流的主查询路径，与查询谓词 ref_kind = ? AND ref_value IN (...) 完全对齐")
@EasyAlias("bizWorkflowRef")
@EntityFileProxy
@FieldNameConstants
public class SysBizWorkflowRefEntity implements ProxyEntityAvailable<SysBizWorkflowRefEntity, SysBizWorkflowRefEntityProxy> {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收会丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "工作流ID")
    private Long workflowId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            comment = "信号类型，取值为 FlowRefScanner.RefSource 枚举名：FIELD_ID审批人字段ID/PERM_KEY字段权限规则/FORM_FIELD表单字段/MAPPING子流程参数映射/EXPRESSION条件表达式token")
    private String refKind;

    @TableColumn(kind = DynamicColumnKind.STRING, length = MAX_VALUE_LENGTH, notNull = BoolDefault.TRUE,
            comment = "信号值（字段ID/字段名/子模型code；EXPRESSION档为表达式中的标识符token，超长信号写入时丢弃）")
    private String refValue;

    @TableColumn(kind = DynamicColumnKind.STRING, length = MAX_DETAIL_LENGTH,
            comment = "命中明细（信号来源节点名，超长截断）")
    private String refDetail;

    @TableColumn(kind = DynamicColumnKind.INT,
            comment = "信号来源版本号：版本表快照=该快照版本号；null=主表草稿信号")
    private Integer refVersion;

    @Column(comment = "创建时间（本行信号的重建时间）", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME)
    private LocalDateTime createTime;

    /**
     * 信号值最大长度，与 {@code refValue} 的 varchar 宽度同源（字段名/字段ID/token 均不超此限）
     */
    public static final int MAX_VALUE_LENGTH = 64;

    /**
     * 命中明细（节点名）的截断宽度
     */
    public static final int MAX_DETAIL_LENGTH = 200;
}
