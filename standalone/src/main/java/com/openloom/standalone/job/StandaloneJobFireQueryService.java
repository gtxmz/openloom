package com.openloom.standalone.job;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.task.JobFireQuery;
import com.openloom.core.domain.task.SysJobFireDTO;
import com.openloom.core.service.task.IJobFireQueryService;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 单机没有触发协调行：列表恒为空，按ID取记录恒为空
 */
@Component
public class StandaloneJobFireQueryService implements IJobFireQueryService {
    @Override
    public EasyPageResult<SysJobFireDTO> getPageList(JobFireQuery query) {
        return new DefaultPageResult<>(0, List.of());
    }

    @Override
    public SysJobFireDTO getById(Long id) {
        return null;
    }
}
