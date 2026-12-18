package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * {@link SysBizWorkflowEntity}
 */
@Data
public class SysBizWorkflowDTO {
    protected Long id;
    @NotNull(message = "所属业务ID不能为空")
    private Long businessId;
    @NotBlank(message = "流程名称不能为空")
    @Length(max = 50, message = "流程名称长度不能超过50个字符")
    private String name;
    private String definition;
    @NotNull(message = "版本号不能为空")
    private Integer version;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    /**
     * 是否已发布过（false未发布，true已发布过）
     */
    private Boolean published;
    /**
     * 流程结束时是否给发起人发送站内消息提醒，默认关闭
     */
    private Boolean finishNotifyEnabled;
    /**
     * 流程标题规则（片段数组）
     */
    private List<FlowTitleRule> flowTitleRule;
    /**
     * 是否有未发布的草稿修改（列表标记用，仅查询返回）
     */
    private Boolean hasDraft;

    public SysBizWorkflowEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizWorkflowEntity.class);
    }
}
