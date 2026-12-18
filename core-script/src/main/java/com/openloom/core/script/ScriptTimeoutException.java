package com.openloom.core.script;

import lombok.Getter;

/**
 * 脚本执行超时异常：由插桩注入的检查点（ScriptDeadline.check）在脚本执行线程内抛出。
 * <p>
 * 同线程中断语义：脚本执行始终运行在调用方线程上（保事务/上下文/ThreadLocal 语义），
 * 超时通过在脚本循环回边与方法入口的检查点抛本异常实现中断，不迁线程、不强杀线程。
 * 异常原样穿透脚本模板（不包装为 ExecuteException），供调用方按既有失败路径处理。
 */
@Getter
public class ScriptTimeoutException extends RuntimeException {
    /**
     * 触发超时的脚本场景名（如 BIZ），无场景信息时为 null
     */
    private final String sceneName;
    /**
     * 触发超时的场景超时阈值（毫秒）
     */
    private final long timeoutMs;

    /**
     * 构造超时异常
     *
     * @param sceneName 脚本场景名（可为null）
     * @param timeoutMs 超时阈值（毫秒）
     */
    public ScriptTimeoutException(String sceneName, long timeoutMs) {
        super("脚本执行超时（场景[" + sceneName + "]，超时阈值" + timeoutMs + "ms），已中断执行");
        this.sceneName = sceneName;
        this.timeoutMs = timeoutMs;
    }

}
