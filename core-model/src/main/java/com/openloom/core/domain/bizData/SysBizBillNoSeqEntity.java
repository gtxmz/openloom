package com.openloom.core.domain.bizData;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizData.proxy.SysBizBillNoSeqEntityProxy;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;
import com.openloom.core.kernel.base.CompEntity;

/**
 * 单据号流水计数器（键=业务ID+日期段渲染值，跨公司共享）
 * <p>单据号的流水段不解读任何历史单据号，取号=「读本行当前值+1 写回」：行不存在从 1 起；
 * 键含日期段渲染值，随周期滚动换行天然实现每月/每日/每年从 1 起；无日期段时键恒为业务ID，序号全局延续。</p>
 * <p>不继承 CompEntity、无 compId 列：单号在同一物理表内跨公司唯一，计数器跨公司共享，
 * 且无租户过滤可在无登录态的引擎链路使用。</p>
 * <p>行随业务事务提交/回滚；三个生成入口（新增/子流程代创建/批量拆分）均持目标主表模型写锁，
 * 同业务串行执行，写回带当前值 CAS 校验兜底，并发推进时显式报错不静默重号。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_bill_no_seq", comment = "单据号流水计数器（键=业务ID+日期段渲染值，跨公司共享）")
@TableIndex(name = "uk_biz_bill_no_seq_key", fields = {"seqKey"}, unique = true, comment = "流水键唯一：业务ID+日期段渲染值（周期滚动换键即换行）")
@EasyAlias("bizBillNoSeq")
@EntityFileProxy
@FieldNameConstants
public class SysBizBillNoSeqEntity extends Entity implements ProxyEntityAvailable<SysBizBillNoSeqEntity, SysBizBillNoSeqEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, notNull = BoolDefault.TRUE, comment = "流水键：业务ID+日期段渲染值下划线连接；不拼公司ID（跨公司共享）；无日期段时键恒为业务ID")
    private String seqKey;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "已发出的最大流水值（取号=该值+1；行不存在从1起）")
    private Long currentValue;
}
