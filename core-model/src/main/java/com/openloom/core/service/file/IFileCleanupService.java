package com.openloom.core.service.file;

import com.openloom.core.domain.file.FileContext;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 附件清理服务：保存成功或审批生效后，删除本次从表单移除、且已确认不再被引用的附件。
 * <p>清理动作在业务事务提交后执行（失败只告警不回滚业务），归属校验在事务内完成；
 * 未保存/被驳回/取消编辑的表单不会触发清理，原附件保持可用。</p>
 */
public interface IFileCleanupService {

    /**
     * 登记并调度附件清理。
     * <p>事务内完成归属校验：附件须登记在当前业务上下文，或曾出现在写入前的数据快照中；
     * 事务提交后回读写入后的数据行复核，仍被引用的附件跳过；被多个上下文共享的存量 fileId
     * 只解除当前上下文登记、不删文件本体。</p>
     *
     * @param removedFileIds  本次从表单移除的附件ID（可为空，空则无动作）
     * @param ownContext      当前业务上下文（BIZ_DATA / BIZ_DATA_DRAFT / PAGE）；为null时不做清理
     * @param beforeRow       写入前的数据快照（可为空；用于兜底证明附件曾属于该数据行）
     * @param afterRowLoader  写入后的数据行读取器（可为空；非空时回读复核是否仍被引用）
     */
    void scheduleCleanup(List<Long> removedFileIds, FileContext ownContext, Map<String, Object> beforeRow,
                         Supplier<Map<String, Object>> afterRowLoader);
}
