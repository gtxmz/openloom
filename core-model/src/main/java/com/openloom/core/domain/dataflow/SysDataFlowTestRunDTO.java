package com.openloom.core.domain.dataflow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

import java.util.Map;

/**
 * 数据处理流试运行请求：直接以内联定义执行，不落运行实例，写节点自动转 dry-run。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowTestRunDTO {
    /**
     * 宿主记录ID（可空，仅用于样例文件归属与展示）
     */
    private Long id;
    /**
     * 宿主场景（API/TASK，缺省 API）
     */
    private String scene;
    /**
     * 待试运行的定义（JSON 图结构）
     */
    @NotBlank(message = "数据处理流定义不能为空")
    private String definition;
    /**
     * 试运行入参（进入变量通道，路径参数/查询参数名 → 值）
     */
    private Map<String, Object> inputVars;
}
