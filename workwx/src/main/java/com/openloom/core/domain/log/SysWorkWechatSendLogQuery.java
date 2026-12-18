package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysWorkWechatSendLogQuery extends SortPageInfo {
    /**
     * 发送时间
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
    /**
     * 企业微信应用名称
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String appName;
    /**
     * 消息类型
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String msgType;
    /**
     * 接收成员
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String touser;
    /**
     * 是否成功
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean success;
    /**
     * 公司/租户ID
     */
    private Long compId;
}
