package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * {@link SysBizScriptEntity}
 */
@Data
public class SysBizScriptDTO {
    protected Long id;
    @NotNull(message = "所属业务ID不能为空")
    private Long businessId;
    @NotBlank(message = "脚本名称不能为空")
    @Length(max = 50, message = "脚本名称长度不能超过50个字符")
    private String name;
    @NotBlank(message = "触发事件不能为空")
    @Length(max = 20, message = "触发事件长度不能超过20个字符")
    private String event;
    private String content;
    @Length(max = 500, message = "描述长度不能超过500个字符")
    private String description;
    @NotNull(message = "是否启用不能为空")
    private Boolean enable;
    @NotNull(message = "是否忽略异常不能为空")
    private Boolean ignoreException;
    /**
     * 脚本执行超时（秒），空=按场景默认
     */
    @Max(value = 86400, message = "脚本执行超时不能大于86400秒（24小时）")
    @Min(value = 1, message = "脚本执行超时不能小于1秒")
    private Integer timeout;

    public SysBizScriptEntity toEntity() {
        return BeanUtils.copyProperties(this, SysBizScriptEntity.class);
    }
}
