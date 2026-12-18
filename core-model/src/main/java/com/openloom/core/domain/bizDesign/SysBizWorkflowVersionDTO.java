package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

/**
 * {@link SysBizWorkflowVersionEntity}
 */
@Data
public class SysBizWorkflowVersionDTO {
    protected Long id;
    @NotNull(message = "所属工作流ID不能为空")
    private Long workflowId;
    @NotNull(message = "版本号不能为空")
    private Integer version;
    private String definition;
    private String source;
    private String description;
    private LocalDateTime createTime;

    public SysBizWorkflowVersionEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizWorkflowVersionEntity.class);
    }
}
