package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.EQUAL;
import static com.easy.query.core.annotation.EasyWhereCondition.Condition.LIKE;

/**
 * MCP 工具调用日志查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysMcpCallLogQuery extends SortPageInfo {
    /**
     * 服务键（精确）
     */
    @EasyWhereCondition(type = EQUAL)
    private String serverKey;
    /**
     * 工具名（模糊）
     */
    @EasyWhereCondition(type = LIKE)
    private String toolName;
    /**
     * 是否成功
     */
    @EasyWhereCondition(type = EQUAL)
    private Boolean ok;
    /**
     * 调用链路标识（精确）
     */
    @EasyWhereCondition(type = EQUAL)
    private String traceId;
    /**
     * 调用所用MCP密钥ID（精确）
     */
    @EasyWhereCondition(type = EQUAL)
    private Long keyId;
    /**
     * 会话标识（精确）
     */
    @EasyWhereCondition(type = EQUAL)
    private String sessionId;
    /**
     * 客户端名称（模糊）
     */
    @EasyWhereCondition(type = LIKE)
    private String clientName;
    /**
     * 时间区间（起、止），由服务内显式拼条件
     */
    private List<LocalDateTime> time;
}
