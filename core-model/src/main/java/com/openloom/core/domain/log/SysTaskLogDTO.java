package com.openloom.core.domain.log;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

@Data
@FieldNameConstants
public class SysTaskLogDTO {
    /**
     * 表的主键，雪花id，数字较大，前端直接接收有可能会导致丢失精度，故在app.yml中longAsString配置为true，转json后会变成字符串
     */
    private Long id;
    /**
     * 任务id，如果是通过系统中的代码添加的定时任务，则该字段为NULL
     */
    private Long taskId;
    /**
     * 节点ID
     */
    Integer nodeId;
    /**
     * 任务名
     */
    String name;
    /**
     * 执行结果
     */
    Boolean success;
    /**
     * 异常堆栈
     */
    String stackTrace;
    /**
     * 开始执行时间
     */
    LocalDateTime time;
    /**
     * 耗时（毫秒）
     */
    Long cost;
    private Long userId;
    /**
     * 触发任务的人
     */
    @ColumnIgnore
    String user;
    /**
     * 被执行的类
     */
    String method;
    /**
     * 执行任务的机器IP
     */
    String machineIp;
}
