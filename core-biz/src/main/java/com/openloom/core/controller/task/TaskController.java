package com.openloom.core.controller.task;

import com.openloom.common.annotation.Log;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.task.JobFireQuery;
import com.openloom.core.domain.task.SysTaskDTO;
import com.openloom.core.domain.log.TaskLogQuery;
import com.openloom.core.domain.task.TaskQuery;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.task.IJobFireQueryService;
import com.openloom.core.service.task.ITaskService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

@Controller
@Mapping("/master/task")
@Valid
@XSlf4j
@Post
@SuperAdmin
public class TaskController {
    @Inject
    private ITaskService taskService;
    @Inject
    private ILogService logService;
    @Inject
    private IJobFireQueryService jobFireQueryService;

    @Mapping("/list")
    public Object list(@Validated TaskQuery query) {
        return taskService.getPageList(query);
    }

    @Mapping("/logList")
    public Object logList(@Validated TaskLogQuery query) {
        return logService.getTaskLogPageList(query);
    }

    @Mapping("/clearLog")
    @Log(module = "定时任务日志", businessType = BusinessType.DELETE)
    public void clearLog() {
        logService.clearTaskLog();
    }

    @Mapping("/buildInList")
    public Object buildInList() {
        return taskService.getBuildInTasks();
    }

    @Mapping("/addOrUpdate")
    @Log(module = "定时任务", businessType = BusinessType.ADD_OR_UPDATE)
    public void addOrUpdate(@Validated SysTaskDTO task) {
        taskService.addOrUpdate(task);
    }

    @Mapping("/versions")
    public Object versions(@NotNull(message = "任务ID不能为空") Long taskId) {
        return taskService.getTaskVersions(taskId);
    }

    @Mapping("/restoreVersion")
    @Log(module = "定时任务", businessType = BusinessType.UPDATE)
    public void restoreVersion(@NotNull(message = "任务ID不能为空") Long taskId,
                               @NotNull(message = "版本号不能为空") Integer version) {
        taskService.restoreTaskVersion(taskId, version);
    }

    @Mapping("/runOnce")
    @Log(module = "定时任务", businessType = BusinessType.OTHER)
    public void runOnce(@NotNull(message = "任务ID不能为空") Long id) {
        taskService.runOnce(id);
    }

    @Mapping("/changeStatus")
    @Log(module = "定时任务", businessType = BusinessType.ADD_OR_UPDATE)
    public void setEnable(@NotNull(message = "任务ID不能为空") Long id, @NotNull(message = "任务状态不能为空") Boolean enable) {
        taskService.changeStatus(id, enable);
    }

    @Mapping("/changeConcurrent")
    @Log(module = "定时任务", businessType = BusinessType.ADD_OR_UPDATE)
    public void setConcurrent(@NotNull(message = "任务ID不能为空") Long id, @NotNull(message = "任务状态不能为空") Boolean concurrent) {
        taskService.changeConcurrent(id, concurrent);
    }

    @Mapping("/changeScheduleMode")
    @Log(module = "定时任务", businessType = BusinessType.ADD_OR_UPDATE)
    public void setScheduleMode(@NotNull(message = "任务ID不能为空") Long id,
                                @NotBlank(message = "调度语义不能为空") String scheduleMode) {
        taskService.changeScheduleMode(id, scheduleMode);
    }

    @Mapping("/fireList")
    public Object fireList(@Validated JobFireQuery query) {
        return jobFireQueryService.getPageList(query);
    }

    @Mapping("/replayFire")
    @Log(module = "定时任务", businessType = BusinessType.OTHER)
    public void replayFire(@NotNull(message = "协调记录ID不能为空") Long fireId) {
        var fire = jobFireQueryService.getById(fireId);
        AssertUtils.notNull(fire, "未找到触发记录[" + fireId + "]");
        taskService.replayFire(fire.getJobKey());
    }

    @Mapping("/delete")
    @Log(module = "定时任务", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "任务ID不能为空") List<Long> ids) {
        taskService.delete(ids);
    }
}
