package com.openloom.core.domain.bizDesign;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

@EqualsAndHashCode(callSuper = true)
@Data
public class BizWorkflowVersionPageQuery extends SortPageInfo {
    @NotNull(message = "工作流ID不能为空")
    private Long workflowId;
}
