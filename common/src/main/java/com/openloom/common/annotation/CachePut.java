package com.openloom.common.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 缓存更新注解，方法成功执行后用返回值更新缓存。
 * <p>
 * 按标签更新时只更新已登记且返回值类型一致（泛型级严格比对）的缓存，不会新增缓存，
 * 各键 TTL 统一覆盖为本次声明的秒数；按缓存键写入时总是写入。
 * <p>
 * 仅对由容器托管的类生效（通过 AOP 拦截），类内部自调用不会触发拦截。
 * <p>
 * 使用约束：
 * <ul>
 *     <li>键与标签在方法成功执行后求值，可用 {@code ${.field}} 占位符引用返回值字段；</li>
 *     <li>返回值为 null 时按键路径不写入、按标签路径删除已登记键；</li>
 *     <li>不得与 {@link Cache}、{@link CacheRemove} 挂在同一方法上（执行序与回填序相反，新值可能被删除）。</li>
 * </ul>
 */
@Inherited
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface CachePut {
    /**
     * 缓存服务名，当前仅支持默认缓存服务，保持空字符串即可
     *
     * @return 缓存服务名
     */
    String service() default "";

    /**
     * 缓存时间（秒），小于或等于 0 时使用默认缓存时间（3600 秒）
     *
     * @return 缓存时间（秒）
     */
    int seconds() default 0;

    /**
     * 要更新的缓存键模板，支持 ${参数名} 占位符，不能包含逗号
     *
     * @return 缓存键模板
     */
    String key() default "";

    /**
     * 要更新的缓存标签模板，多个以逗号分隔
     *
     * @return 缓存标签模板
     */
    String tags() default "";
}
