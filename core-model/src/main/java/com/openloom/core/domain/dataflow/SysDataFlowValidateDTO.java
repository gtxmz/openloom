package com.openloom.core.domain.dataflow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 数据处理流定义校验请求：内联定义 + 宿主场景。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowValidateDTO {
    /**
     * 宿主场景（API/TASK，缺省 API）
     */
    private String scene;
    /**
     * 待校验的定义（JSON 图结构）
     */
    @NotBlank(message = "数据处理流定义不能为空")
    private String definition;
}
