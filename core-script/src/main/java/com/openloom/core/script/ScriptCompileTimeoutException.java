package com.openloom.core.script;

import lombok.Getter;

/**
 * 脚本编译超时异常：编译阶段（javac 编译、类加载、字节码守卫扫描）耗时超过独立编译上限时抛出。
 * <p>与 {@link ScriptTimeoutException}（执行阶段被检查点中断）严格区分：
 * 编译阶段不注入检查点、不可中断，因此本异常只能在编译结束后识别并快速失败，
 * 错误文案明确指出是「编译」超时，避免被误读为脚本执行过慢。</p>
 */
@Getter
public class ScriptCompileTimeoutException extends RuntimeException {
    /**
     * 触发超时的脚本场景名（如 BIZ）
     */
    private final String sceneName;
    /**
     * 本次编译耗时（毫秒）
     */
    private final long costMs;
    /**
     * 编译阶段上限（毫秒）
     */
    private final long limitMs;

    /**
     * 构造编译超时异常
     *
     * @param sceneName 脚本场景名（可为null）
     * @param costMs    本次编译耗时（毫秒）
     * @param limitMs   编译阶段上限（毫秒）
     */
    public ScriptCompileTimeoutException(String sceneName, long costMs, long limitMs) {
        super("脚本编译超时（场景[" + sceneName + "]，编译耗时" + costMs + "ms 超过编译上限" + limitMs
                + "ms，本次未执行；执行超时另计，不含编译时间）");
        this.sceneName = sceneName;
        this.costMs = costMs;
        this.limitMs = limitMs;
    }
}
