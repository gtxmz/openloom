package com.openloom.core.service.log;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.log.LogExportInfoDTO;
import com.openloom.core.domain.log.LogExportStartDTO;
import com.openloom.core.domain.log.LogExportTaskDTO;
import com.openloom.core.kernel.common.PageInfo;

/**
 * 进程日志文件导出服务（仅超级管理员）
 */
public interface ILogFileExportService {
    /**
     * 查询导出能力信息
     *
     * @return 模式、最大日期跨度、保留小时等
     */
    LogExportInfoDTO info();

    /**
     * 发起导出任务
     *
     * @param dto 日期范围（集群模式必填）
     * @return 任务ID
     */
    Long start(LogExportStartDTO dto);

    /**
     * 当前运行中或最近一次任务快照
     *
     * @return 任务快照，无任务时返回 null
     */
    LogExportTaskDTO current();

    /**
     * 分页查询保留期内的导出历史
     *
     * @param query 分页参数
     * @return 历史任务分页
     */
    EasyPageResult<LogExportTaskDTO> history(PageInfo query);

    /**
     * 下载已完成的导出压缩包
     *
     * @param taskId 任务ID
     */
    void download(Long taskId);
}
