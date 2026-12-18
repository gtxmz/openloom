package com.openloom.core.script.dto;

import lombok.Data;

/**
 * 脚本巡检违规项：存量脚本按运行声明集走沙箱编译（只编译不执行）时的失败记录
 */
@Data
public class ScriptViolationDTO {
    /**
     * 来源表名（sys_biz_script/sys_dynamic_api/sys_api_config/sys_task/sys_config）
     */
    private String source;
    /**
     * 记录ID
     */
    private Long recordId;
    /**
     * 记录名称（脚本名/接口名/接口编码/任务名/配置键）
     */
    private String name;
    /**
     * 违规脚本字段（content/script/resultAnalyzer/validate）
     */
    private String field;
    /**
     * 违规原因（沙箱拒绝原因或编译错误信息）
     */
    private String reason;
}
