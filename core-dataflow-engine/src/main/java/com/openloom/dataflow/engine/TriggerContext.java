package com.openloom.dataflow.engine;

import com.openloom.dataflow.spi.DfTriggerTypeEnum;

import java.util.Map;

/**
 * 触发上下文：描述"谁、以什么方式、带着什么入参"触发本次运行；引擎只依赖本对象，不感知入口形态（API/定时/手动）。
 *
 * @param source       触发类型
 * @param operatorId   运行身份用户ID（审计与表达式引用，不参与数据源权限判断）
 * @param operatorName 运行身份用户名称快照
 * @param compId       运行归属租户（取流定义固化值；匿名 API 下也保持归属）
 * @param ip           触发来源IP
 * @param inputVars    触发入参（API 查询参数/请求体/定时任务参数），进入变量通道
 * @param apiId        触发的 API 入口ID（API 触发时非空）
 * @param taskLogId    定时任务日志ID（CRON 触发时非空）
 * @since 0.0.1
 */
public record TriggerContext(DfTriggerTypeEnum source,
                             Long operatorId,
                             String operatorName,
                             Long compId,
                             String ip,
                             Map<String, Object> inputVars,
                             Long apiId,
                             Long taskLogId) {

    /**
     * 构造手动/试运行触发上下文
     *
     * @param operatorId   当前用户ID
     * @param operatorName 当前用户名称
     * @param compId       当前租户
     * @param ip           来源IP
     * @param inputVars    试运行入参
     * @return 触发上下文
     */
    public static TriggerContext manual(Long operatorId, String operatorName, Long compId, String ip,
                                        Map<String, Object> inputVars) {
        return new TriggerContext(DfTriggerTypeEnum.MANUAL, operatorId, operatorName, compId, ip,
                inputVars == null ? Map.of() : inputVars, null, null);
    }

    /**
     * 构造 API 入口触发上下文（调用方身份仅用于审计与表达式；数据源权限不按其校验）
     *
     * @param operatorId   调用方用户ID（匿名时为空）
     * @param operatorName 调用方用户名称快照
     * @param compId       调用方租户（匿名时为空，运行记录回落流定义固化租户）
     * @param ip           触发来源IP
     * @param inputVars    入参映射后的变量通道入参
     * @param apiId        触发的 API 入口ID
     * @return 触发上下文
     */
    public static TriggerContext api(Long operatorId, String operatorName, Long compId, String ip,
                                     Map<String, Object> inputVars, Long apiId) {
        return new TriggerContext(DfTriggerTypeEnum.API, operatorId, operatorName, compId, ip,
                inputVars == null ? Map.of() : inputVars, apiId, null);
    }

    /**
     * 构造定时任务触发上下文（任务配置人为运行身份，可为空）
     *
     * @param operatorId   任务配置人用户ID，可空
     * @param operatorName 任务配置人名称快照
     * @param compId       任务所属租户
     * @param inputVars    任务参数（进入变量通道），可空
     * @param taskLogId    任务日志ID
     * @return 触发上下文
     */
    public static TriggerContext cron(Long operatorId, String operatorName, Long compId,
                                      Map<String, Object> inputVars, Long taskLogId) {
        return new TriggerContext(DfTriggerTypeEnum.CRON, operatorId, operatorName, compId, null,
                inputVars == null ? Map.of() : inputVars, null, taskLogId);
    }
}
