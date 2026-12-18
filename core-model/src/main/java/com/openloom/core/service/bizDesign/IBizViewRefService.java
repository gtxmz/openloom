package com.openloom.core.service.bizDesign;

import com.openloom.core.domain.bizDesign.SysBizViewRefEntity;
import com.openloom.core.domain.bizDesign.ViewRefRebuildResultDTO;

import java.util.Collection;
import java.util.List;

/**
 * 业务视图引用反向表的维护与查询（真源是 {@code sys_biz_view} 的 schema/overrides，本表只是它的倒排）
 */
public interface IBizViewRefService {
    /**
     * 重建单个视图的引用信号（按 viewId 物理删后批量插，幂等）
     * <p>视图不存在或已逻辑删除时等价于清空该视图的信号。</p>
     * <p><b>失败必须抛异常，不得静默吞掉</b>：本方法在视图保存的事务内调用，
     * 静默 catch 在 PostgreSQL/Kingbase/Gauss 上是最坏情况——事务已 abort，主写入回滚但方法返回「成功」。</p>
     *
     * @param viewId 视图ID
     */
    void rebuild(Long viewId);

    /**
     * 重建单个视图的引用信号，失败只记日志不抛异常
     * <p>仅供不在事务内、且引用维护失败不该影响主流程的场合使用（如启动补齐的逐视图循环）。
     * 视图保存路径必须用 {@link #rebuild(Long)}</p>
     *
     * @param viewId 视图ID
     */
    void rebuildQuietly(Long viewId);

    /**
     * 全量重建所有视图的引用信号（按 id 游标分批扫描，单个视图失败不中断整体）
     *
     * @param reason 触发原因（仅日志用，如「启动补齐」「管理员手动重建」）
     * @return 重建结果
     */
    ViewRefRebuildResultDTO rebuildAll(String reason);

    /**
     * 按信号类型反查引用行（走 {@code idx_biz_view_ref_lookup(ref_kind, ref_value)}）
     * <p>按类型分次查询而不是拼一个跨类型的 OR：只带 ref_value 的条件用不上该索引的最左列，会退化成全表扫</p>
     *
     * @param refKind   信号类型（见 {@link SysBizViewRefEntity} 的 KIND_* 常量）
     * @param refValues 信号值集合，为空时直接返回空列表（不发无 where 的查询）
     * @return 命中的信号行
     */
    List<SysBizViewRefEntity> findRefs(String refKind, Collection<String> refValues);
}
