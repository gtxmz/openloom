package com.openloom.core.service.perm;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.domain.perm.PermExportTask;
import com.openloom.core.domain.perm.PermExportType;
import com.openloom.core.domain.perm.SysPermExportTaskDTO;
import com.openloom.core.domain.perm.SysPermExportTaskEntity;

import java.util.List;
import com.openloom.core.service.file.IFileService;

public interface IPermExportService {
    /**
     * 发起权限导出异步任务（全局同一时刻仅允许一个任务运行，ThreadUtils 后台执行并逐批流式写临时文件）
     *
     * @param types 要导出的类型列表（每个类型对应导出文件中的一个sheet）
     * @return 任务ID
     */
    Long exportStart(List<PermExportType> types);

    /**
     * 查询当前运行中的导出任务（全局唯一，可能由他人发起，持导出权限者均可见）
     *
     * @return 任务快照（含状态/当前类型/已处理行数/发起人，不下发文件ID）；无运行任务返回 null
     */
    PermExportTask exportCurrent();

    /**
     * 分页查询导出历史（本租户记录，创建时间倒序）
     *
     * @param query 分页参数
     * @return 历史任务分页（DTO出参透出审计时间字段，不下发文件ID）
     */
    EasyPageResult<SysPermExportTaskDTO> exportHistory(PageInfo query);

    /**
     * 获取导出完成的任务（本租户内即可下载，不限发起人）
     *
     * @param taskId 任务ID
     * @return 任务记录（含托管文件ID与下载文件名，供Controller经IFileService.readToResponse流式下载）
     */
    SysPermExportTaskEntity exportDownload(Long taskId);

    /**
     * 一键清空导出历史（仅终态记录：删除托管文件与任务行，运行中任务不受影响）
     */
    void exportClear();
}
