package com.openloom.core.domain.bizModule;

import com.openloom.core.kernel.common.PageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

@EqualsAndHashCode(callSuper = true)
@Data
public class BusinessQuery extends PageInfo {
    @NotNull(message = "业务模块ID不能为空")
    private Long moduleId;
}
