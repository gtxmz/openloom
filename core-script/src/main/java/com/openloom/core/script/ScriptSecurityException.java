package com.openloom.core.script;

/**
 * 脚本沙箱拒绝异常：脚本引用了类白名单之外的类、调用了被禁止的方法，
 * 或沙箱内部对字节码的扫描/插桩发生异常时抛出（fail-closed，绝不放行原始字节码）。
 * <p>
 * 保存校验期（编译）与执行期（类加载兜底）均可能抛出；异常原样穿透脚本模板（不包装为 ExecuteException），
 * 保证调用方能识别"沙箱拒绝"这一独立失败语义。
 */
public class ScriptSecurityException extends RuntimeException {
    /**
     * 构造沙箱拒绝异常
     *
     * @param message 拒绝原因说明
     */
    public ScriptSecurityException(String message) {
        super(message);
    }

    /**
     * 构造沙箱拒绝异常
     *
     * @param message 拒绝原因说明
     * @param cause   原始异常
     */
    public ScriptSecurityException(String message, Throwable cause) {
        super(message, cause);
    }
}
