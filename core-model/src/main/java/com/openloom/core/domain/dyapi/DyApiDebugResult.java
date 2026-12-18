package com.openloom.core.domain.dyapi;

import lombok.Data;

/**
 * 动态接口调试执行结果（调试为草稿试运行：服务端异常转为结果返回，前端按状态码展示徽标而不弹全局错误）
 */
@Data
public class DyApiDebugResult {
    /**
     * 业务状态码（200=执行成功；500=执行失败）
     */
    private int code;
    /**
     * 结果标签（执行成功/执行失败）
     */
    private String title;
    /**
     * 提示信息（失败时为异常消息）
     */
    private String msg;
    /**
     * 服务端执行耗时（毫秒）
     */
    private long elapsedMs;
    /**
     * 执行结果（查询=结果行列表；更新=影响行数；失败时为 null）
     */
    private Object data;
}
