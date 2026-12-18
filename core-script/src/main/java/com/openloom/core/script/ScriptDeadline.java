package com.openloom.core.script;

/**
 * 脚本执行截止时间（ThreadLocal 栈，线程内可嵌套）。
 * <p>
 * 每次脚本执行经 {@link #open(ScriptScene, Integer)} 压入一档超时预算（记录级超时为null时按场景默认），
 * 执行结束（try-with-resources close）恢复前一档；
 * 嵌套执行时内层截止时间取 {@code min(now + 场景超时, 继承的截止时间)}，内层永不超外层预算。
 * 虚拟线程下 ThreadLocal 按线程独立，各脚本执行互不影响。
 * <p>
 * {@link #check()} 为 ASM 插桩目标方法（脚本方法入口与循环回边处注入），
 * 无预算时放行；超时后抛 {@link ScriptTimeoutException}。超时一旦触发，该档预算置为"已超时"粘性状态，
 * 后续检查点继续抛出（防脚本以 catch(Throwable) 吞掉单次异常后恢复执行），直至本档 close。
 * <p>
 * 注意：检查点只能打断脚本字节码自身的循环/递归；正则灾难回溯、BigDecimal 巨型计算、
 * 注入对象（db/HttpSupport 等）内部的长操作不含脚本回边，检查点不可中断（已知边界）。
 * 线程阻塞原语（Thread.sleep/join、TimeUnit.sleep、LockSupport.park*、Object.wait）已由
 * {@link BytecodeGuard} 在指令级整体禁调用，脚本无法借此让检查点失效。
 */
public final class ScriptDeadline {
    /**
     * 当前线程的截止时间栈顶
     */
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();
    /**
     * 毫秒转纳秒换算系数
     */
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private ScriptDeadline() {
    }

    /**
     * 打开一档超时预算并入栈（按场景默认超时）
     *
     * @param scene 脚本场景（决定超时阈值来源）
     * @return 预算作用域，使用后须 close 恢复前一档（配合 try-with-resources）
     */
    public static Scope open(ScriptScene scene) {
        return open(scene, null);
    }

    /**
     * 打开一档超时预算并入栈（可带记录级超时）
     *
     * @param scene          脚本场景（记录级超时为空时决定超时阈值来源）
     * @param timeoutSeconds 记录级超时（秒），null或非正数时按场景默认超时
     * @return 预算作用域，使用后须 close 恢复前一档（配合 try-with-resources）
     */
    public static Scope open(ScriptScene scene, Integer timeoutSeconds) {
        long timeoutMs = timeoutSeconds != null && timeoutSeconds > 0
                ? timeoutSeconds * 1000L
                : scene.getTimeoutMs();
        long deadlineNanos = saturatingAdd(System.nanoTime(), timeoutMs * NANOS_PER_MILLI);
        Scope prev = CURRENT.get();
        if (prev != null && prev.deadlineNanos < deadlineNanos) {
            //继承外层更早的截止时间，内层永不超外层预算
            deadlineNanos = prev.deadlineNanos;
        }
        Scope scope = new Scope(scene, deadlineNanos, prev, timeoutMs);
        CURRENT.set(scope);
        return scope;
    }

    /**
     * 检查点：由插桩在脚本方法入口与循环回边处调用（方法名与描述符被写死在注入指令中，勿改名）。
     * <p>
     * 无预算（非脚本路径）时放行；已超时则抛 {@link ScriptTimeoutException}，并将本档置为粘性超时状态。
     */
    public static void check() {
        Scope scope = CURRENT.get();
        if (scope == null) {
            return;
        }
        if (scope.expired || System.nanoTime() - scope.deadlineNanos > 0) {
            scope.expired = true;
            throw new ScriptTimeoutException(scope.scene.name(), scope.timeoutMs);
        }
    }

    /**
     * 饱和加法：防毫秒转纳秒后溢出
     *
     * @param a 加数
     * @param b 加数
     * @return 相加结果；溢出时返回 {@link Long#MAX_VALUE}
     */
    private static long saturatingAdd(long a, long b) {
        long result = a + b;
        if (((a ^ result) & (b ^ result)) < 0) {
            return Long.MAX_VALUE;
        }
        return result;
    }

    /**
     * 超时预算作用域：记录本档截止时间与前一档，close 时恢复前一档
     */
    public static final class Scope implements AutoCloseable {
        /**
         * 本档脚本场景
         */
        private final ScriptScene scene;
        /**
         * 本档截止时间（System.nanoTime 时钟）
         */
        private final long deadlineNanos;
        /**
         * 前一档作用域（无嵌套时为null）
         */
        private final Scope prev;
        /**
         * 本档原始超时阈值（毫秒，用于异常文案）
         */
        private final long timeoutMs;
        /**
         * 粘性超时标记：一旦触发超时，本档内所有后续检查点持续抛出
         */
        private volatile boolean expired;

        private Scope(ScriptScene scene, long deadlineNanos, Scope prev, long timeoutMs) {
            this.scene = scene;
            this.deadlineNanos = deadlineNanos;
            this.prev = prev;
            this.timeoutMs = timeoutMs;
        }

        /**
         * 关闭本档预算，恢复前一档
         */
        @Override
        public void close() {
            if (prev == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(prev);
            }
        }
    }
}
