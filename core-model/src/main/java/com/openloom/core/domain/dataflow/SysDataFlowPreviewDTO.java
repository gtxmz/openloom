package com.openloom.core.domain.dataflow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.Map;

/**
 * 数据流节点预览请求：按单个节点的当前配置取少量数据，供设计器属性面板展示（不落运行实例、不执行写操作）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowPreviewDTO {
    /**
     * 节点类型（builtin:* / biz:*）
     */
    @NotBlank(message = "节点类型不能为空")
    private String nodeType;
    /**
     * 节点配置（与画布中该节点 properties 同构）
     */
    @NotNull(message = "节点配置不能为空")
    private Map<String, Object> properties;
    /**
     * 预览行数（缺省 50，最大 200）
     */
    private Integer limit;
    /**
     * 查询超时秒数（缺省 15，最大 60）
     */
    private Integer timeoutSeconds;
    /**
     * 预览入参（进入变量通道，用于 {{ }} 表达式求值）
     */
    private Map<String, Object> inputVars;
}
