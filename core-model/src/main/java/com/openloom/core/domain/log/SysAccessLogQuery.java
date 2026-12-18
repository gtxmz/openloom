package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysAccessLogQuery extends SortPageInfo {
    /**
     * 请求的地址
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String url;
    /**
     * 请求方法（GET、POST、PUT、DELETE、OPTIONS）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String method;
    /**
     * 响应本次请求的action方法
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String action;
    /**
     * 请求者的IP
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String ip;
    /**
     * 访问时间
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
    /**
     * 本次请求的用户
     */
    private String user;
    /**
     * 接口响应耗费的时间（毫秒）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<Long> cost;
    /**
     * 用户浏览器信息
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String browser;
    /**
     * 浏览器指纹ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String browserId;
    /**
     * 跟踪ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long traceId;
    /**
     * 公司/租户ID
     */
    private Long compId;
    /**
     * 是否成功
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean success;
}
