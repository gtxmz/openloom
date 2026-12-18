package com.openloom.core.service.task;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.task.SysTaskDTO;
import com.openloom.core.domain.task.SysTaskVersionDTO;
import com.openloom.core.domain.task.TaskQuery;

import java.time.ZonedDateTime;
import java.util.List;

/**
 * 定时任务服务类
 */
public interface ITaskService {
    /**
     * 分页获取定时任务列表
     *
     * @param query 查询参数
     * @return 定时任务列表
     */
    EasyPageResult<SysTaskDTO> getPageList(TaskQuery query);

    /**
     * 获取内置定时任务列表
     *
     * @return 定时任务列表
     */
    List<SysTaskDTO> getBuildInTasks();

    /**
     * 新增cron定时任务
     *
     * @param task 任务信息
     */
    void addOrUpdate(SysTaskDTO task);

    /**
     * 查询任务脚本版本历史（仅保留最近20个版本）
     *
     * @param taskId 任务ID
     * @return 当前版本号与版本行列表
     */
    VersionListDTO<SysTaskVersionDTO> getTaskVersions(Long taskId);

    /**
     * 恢复历史脚本版本（生成新版本，任务名称/cron/超时等配置不变）
     *
     * @param taskId  任务ID
     * @param version 要恢复的历史版本号
     */
    void restoreTaskVersion(Long taskId, Integer version);

    /**
     * 立即执行一次定时任务
     *
     * @param id 任务ID
     */
    void runOnce(long id);

    /**
     * 设置定时任务状态
     *
     * @param id     任务ID
     * @param enable 是否启用
     */
    void changeStatus(long id, boolean enable);

    /**
     * 设置定时任务是否允许并发执行
     *
     * @param id         任务ID
     * @param concurrent 是否允许并发执行
     */
    void changeConcurrent(long id, boolean concurrent);

    /**
     * 设置定时任务调度语义
     *
     * @param id           任务ID
     * @param scheduleMode 调度语义（CLUSTER_SINGLE/ALL_NODES/LEADER_ONLY）
     */
    void changeScheduleMode(long id, String scheduleMode);

    /**
     * 对历史触发记录补跑一次：以 REPLAY 来源重新登记一份计划并执行
     *
     * @param jobKey 任务标识
     */
    void replayFire(String jobKey);

    /**
     * 删除定时任务
     *
     * @param ids 任务ID列表
     */
    void delete(List<Long> ids);

    /**
     * 更新上次运行时间及下次运行时间
     *
     * @param id          任务ID
     * @param lastRunTime 是否更新上次运行时间
     * @param nextRunTime 是否更新下次运行时间
     */
    void updateRunTime(Long id, boolean lastRunTime, boolean nextRunTime);

    /**
     * 更新内置定时任务上次运行时间为当前时间
     */
    void updateBuildInTaskLastRunTime(String name);

    /**
     * 获取定时任务
     *
     * @param id 任务ID
     * @return 定时任务
     */
    SysTaskDTO getTask(Long id);

    /**
     * 获取定时任务
     *
     * @param name 任务名
     * @return 定时任务
     */
    SysTaskDTO getTask(String name);

    /**
     * 获取定时任务下次运行时间
     *
     * @param id    任务ID
     * @param count 获取数量
     * @return 下次运行时间列表
     */
    List<ZonedDateTime> getTaskNextRunTime(Long id, int count);

    /**
     * 获取定时任务下次运行时间
     *
     * @param name  任务名
     * @param count 获取数量
     * @return 下次运行时间列表
     */
    List<ZonedDateTime> getTaskNextRunTime(String name, int count);

    /**
     * 获取cron表达式下次运行时间
     *
     * @param cron  cron表达式
     * @param count 获取数量
     * @return 下次运行时间列表
     */
    List<ZonedDateTime> getCronNextRunTime(String cron, int count);
}
