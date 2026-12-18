package com.openloom.cluster.job;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.domain.task.JobFireQuery;
import com.openloom.core.domain.task.SysJobFireDTO;
import com.openloom.core.service.task.IJobFireQueryService;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 集群触发协调记录查询：直接读 sys_job_fire
 */
@Component
public class DistributedJobFireQueryService implements IJobFireQueryService {
    @Inject
    private EasyEntityQuery db;

    @Override
    public EasyPageResult<SysJobFireDTO> getPageList(JobFireQuery query) {
        return db.queryable(SysJobFireEntity.class)
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysJobFireDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public SysJobFireDTO getById(Long id) {
        return db.queryable(SysJobFireEntity.class)
                .where(f -> f.id().eq(id))
                .select(SysJobFireDTO.class)
                .firstOrNull();
    }
}
