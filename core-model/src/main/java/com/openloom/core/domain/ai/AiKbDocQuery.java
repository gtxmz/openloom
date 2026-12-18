package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 知识库文档分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiKbDocQuery extends SortPageInfo {
    /**
     * 所属知识库id
     */
    @NotNull(message = "知识库ID不能为空")
    private Long kbId;
    /**
     * 文件名（模糊匹配）
     */
    private String fileName;
    /**
     * 编码状态（PENDING=待编码，ENCODING=编码中，READY=完成，FAILED=失败）
     */
    private AiDocStatusEnum status;
}
