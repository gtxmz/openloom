package com.openloom.core.controller.log;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.log.LogExportInfoDTO;
import com.openloom.core.domain.log.LogExportStartDTO;
import com.openloom.core.domain.log.LogExportTaskDTO;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.service.log.ILogFileExportService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 进程日志文件导出接口（仅超级管理员）
 */
@Controller
@Mapping("/log/export")
@Post
@Valid
@XSlf4j
public class LogExportController {
    @Inject
    private ILogFileExportService logFileExportService;

    /**
     * 导出能力信息（集群模式、最大日期跨度、保留时长）
     *
     * @return 能力信息
     */
    @Mapping("/info")
    @SuperAdmin
    @AccessLogIgnore
    public LogExportInfoDTO info() {
        return logFileExportService.info();
    }

    /**
     * 发起异步导出任务
     *
     * @param dto 日期范围（集群模式必填）
     * @return 任务ID
     */
    @Mapping("/start")
    @SuperAdmin
    @AccessLogIgnore
    @Log(module = "进程日志导出", businessType = BusinessType.SELECT)
    public Long start(LogExportStartDTO dto) {
        return logFileExportService.start(dto);
    }

    /**
     * 当前运行中或最近一次任务快照
     *
     * @return 任务快照
     */
    @Mapping("/current")
    @SuperAdmin
    @AccessLogIgnore
    public LogExportTaskDTO current() {
        return logFileExportService.current();
    }

    /**
     * 保留期内的导出历史分页
     *
     * @param query 分页参数
     * @return 历史任务分页
     */
    @Mapping("/history")
    @SuperAdmin
    @AccessLogIgnore
    public EasyPageResult<LogExportTaskDTO> history(@Validated PageInfo query) {
        return logFileExportService.history(query);
    }

    /**
     * 下载已完成的导出压缩包（GET 新窗口直下）
     *
     * @param taskId 任务ID
     */
    @Mapping("/download")
    @Get
    @SuperAdmin
    @AccessLogIgnore
    public void download(@NotNull(message = "任务ID不能为空") Long taskId) {
        logFileExportService.download(taskId);
    }
}
