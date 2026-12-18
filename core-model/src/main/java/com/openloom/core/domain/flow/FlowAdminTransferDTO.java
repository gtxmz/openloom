package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Size;

import java.util.List;

/**
 * 管理员批量转办入参（跨实例，可一次转交多条待办给同一目标人）
 */
@Data
public class FlowAdminTransferDTO {
    /**
     * 待办任务ID集合（须为 PENDING 任务）
     */
    @NotEmpty(message = "待转办任务不能为空")
    @Size(max = 200, message = "单次最多转办200条")
    private List<Long> taskIds;
    /**
     * 目标办理人用户ID（须为本租户启用用户）
     */
    @NotNull(message = "目标办理人不能为空")
    private Long targetUserId;
    /**
     * 转办意见（留痕，可空）
     */
    private String comment;
}
