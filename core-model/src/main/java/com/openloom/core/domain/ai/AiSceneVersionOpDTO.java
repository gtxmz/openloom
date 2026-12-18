package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI生成场景版本操作入参（发布 / 回滚）
 */
@Data
public class AiSceneVersionOpDTO {
    /**
     * 场景id
     */
    @NotNull(message = "参数[场景id]不能为空")
    private Long id;
    /**
     * 目标版本号（发布时可为空：按当前场景配置生成并发布，仅用于无任何版本记录的存量场景）
     */
    private Integer version;
}
