package com.openloom.core.service.task;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.task.JobFireQuery;
import com.openloom.core.domain.task.SysJobFireDTO;

/**
 * 任务触发协调记录查询：集群模式读 sys_job_fire，单机模式没有协调行（返回空页）。
 */
public interface IJobFireQueryService {
    /**
     * 分页查询触发协调记录
     *
     * @param query 查询条件
     * @return 协调记录分页
     */
    EasyPageResult<SysJobFireDTO> getPageList(JobFireQuery query);

    /**
     * 按ID取单条协调记录
     *
     * @param id 记录ID
     * @return 协调记录；不存在返回 null
     */
    SysJobFireDTO getById(Long id);
}
