package com.openloom.core.service.bizDesign;

import com.openloom.core.domain.bizDesign.SysBizWorkflowRefEntity;

import java.util.Collection;
import java.util.List;

/**
 * 业务工作流引用反向表的维护与查询（真源是 {@code sys_biz_workflow} 的 definition 与
 * {@code sys_biz_workflow_version} 的版本快照，本表只是它们的倒排）
 * <p>与 {@link IBizViewRefService} 对称：信号落表后引用查询只走索引反查，与版本数无关。</p>
 */
public interface IBizWorkflowRefService {
    /**
     * 重建单个工作流的引用信号（按 workflowId 物理删后批量插，幂等）
     * <p>信号来源覆盖主表草稿（refVersion 为 null）与全部发布版本快照。
     * 工作流不存在或已逻辑删除时等价于清空该工作流的信号。</p>
     * <p><b>失败必须抛异常，不得静默吞掉</b>：本方法在工作流保存/发布的事务内调用，
     * 静默 catch 在 PostgreSQL/Kingbase/Gauss 上是最坏情况——事务已 abort，主写入回滚但方法返回「成功」。</p>
     *
     * @param workflowId 工作流ID
     */
    void rebuild(Long workflowId);

    /**
     * 重建单个工作流的引用信号，失败只记日志不抛异常
     * <p>仅供不在事务内、且引用维护失败不该影响主流程的场合使用（如启动补齐的逐工作流循环）。
     * 工作流保存/发布路径必须用 {@link #rebuild(Long)}</p>
     *
     * @param workflowId 工作流ID
     */
    void rebuildQuietly(Long workflowId);

    /**
     * 全量重建所有工作流的引用信号（按 id 游标分批扫描，单个工作流失败不中断整体）
     *
     * @param reason 触发原因（仅日志用，如「启动补齐」）
     */
    void rebuildAll(String reason);

    /**
     * 按信号类型反查引用行（走 {@code idx_biz_workflow_ref_lookup(ref_kind, ref_value)}）
     * <p>按类型分次查询而不是拼一个跨类型的 OR：只带 ref_value 的条件用不上该索引的最左列，会退化成全表扫</p>
     *
     * @param refKind   信号类型（FlowRefScanner.RefSource 枚举名）
     * @param refValues 信号值集合，为空时直接返回空列表（不发无 where 的查询）
     * @return 命中的信号行
     */
    List<SysBizWorkflowRefEntity> findRefs(String refKind, Collection<String> refValues);
}
