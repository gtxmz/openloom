package com.openloom.core.service.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.bizData.BizDataExportQuery;
import com.openloom.core.domain.bizQuery.BizExportTaskDTO;
import com.openloom.core.domain.bizQuery.SysBizExportTaskDTO;
import com.openloom.core.domain.bizQuery.SysBizExportTaskEntity;
import com.openloom.core.kernel.common.PageInfo;

/**
 * 业务列表导出任务服务：把同步直下改造为异步任务（全局同一时刻仅一个任务，记录与文件仅发起人本人可见）。
 *
 * <p>任务行持久化于 {@code sys_biz_export_task}，运行期进度快照走缓存；异步线程凭请求快照重建导出请求，
 * 导出完成后文件移交 IFileService 托管，任务只保留 fileId，历史记录可重复下载。</p>
 */
public interface IBizExportTaskService {
    /**
     * 发起导出任务：校验并发与参数后建任务行、置全局运行标记，异步执行导出。
     *
     * @param query 导出请求（modelId 为空时按 planId 归属模型回填）
     * @return 任务ID
     */
    Long exportStart(BizDataExportQuery query);

    /**
     * 查询本人进行中的导出任务（任务全局唯一，非本人发起时返回 null）。
     *
     * @return 任务快照；无进行中任务或非本人发起时返回 null
     */
    BizExportTaskDTO exportCurrent();

    /**
     * 分页查询本人导出历史（创建时间倒序，不下发 fileId）。
     *
     * @param query 分页参数
     * @return 历史任务分页
     */
    EasyPageResult<SysBizExportTaskDTO> exportHistory(PageInfo query);

    /**
     * 清空本人导出历史（仅终态记录：先删托管文件再删任务行，进行中任务不受影响）。
     */
    void exportClear();

    /**
     * 获取本人已完成的导出任务（含托管文件ID与下载文件名，供Controller流式下载）。
     *
     * @param taskId 任务ID
     * @return 任务记录
     */
    SysBizExportTaskEntity exportDownload(Long taskId);
}
