package com.openloom.core.domain.dataflow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

import java.util.Map;

/**
 * 通知渠道实例的保存/展示结构：params 以对象形态进出（入库为 JSON 文本）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataflowNotifyChannelDTO {
    /**
     * 渠道ID（新增时为空）
     */
    private Long id;
    /**
     * 渠道名称
     */
    @NotBlank(message = "渠道名称不能为空")
    private String name;
    /**
     * 渠道类型编码（对应通知渠道发送器的 typeCode）
     */
    @NotBlank(message = "渠道类型不能为空")
    private String typeCode;
    /**
     * 是否启用（缺省视为启用）
     */
    private Boolean enabled;
    /**
     * 渠道参数（字段由渠道类型的参数表单定义）
     */
    private Map<String, Object> params;
    /**
     * 备注
     */
    private String remark;
}
