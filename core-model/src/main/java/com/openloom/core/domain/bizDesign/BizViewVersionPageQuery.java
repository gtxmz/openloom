package com.openloom.core.domain.bizDesign;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

@EqualsAndHashCode(callSuper = true)
@Data
public class BizViewVersionPageQuery extends SortPageInfo {
    @NotNull(message = "视图ID不能为空")
    private Long viewId;
}
