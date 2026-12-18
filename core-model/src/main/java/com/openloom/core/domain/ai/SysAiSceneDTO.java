package com.openloom.core.domain.ai;

import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.Length;

/**
 * AI生成场景新增/更新入参
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysAiSceneDTO extends SysAiSceneListDTO {
    /**
     * 系统提示词（场景级生成约束）
     */
    @Length(max = 20000, message = "参数[系统提示词]长度不能大于20000")
    private String systemPrompt;
    /**
     * 策略覆盖（JSON，超时/压缩阈值等，可空则用全局默认）
     */
    private String policyJson;

    /**
     * 转换为实体
     *
     * @return 场景实体
     */
    public SysAiSceneEntity toEntity() {
        return BeanUtils.copyProperties(this, SysAiSceneEntity.class);
    }
}
