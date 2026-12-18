package com.openloom.common.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 缓存移除注解，方法成功执行后按缓存键与缓存标签清理缓存。
 * <p>
 * 仅对由容器托管的类生效（通过 AOP 拦截），类内部自调用不会触发拦截。
 * <p>
 * 使用约束：
 * <ul>
 *     <li>键与标签在方法成功执行后求值，可用 {@code ${.field}} 占位符引用返回值字段；</li>
 *     <li>不得与 {@link Cache}、{@link CachePut} 挂在同一方法上（执行序与回填序相反，新值可能被删除）。</li>
 * </ul>
 */
@Inherited
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface CacheRemove {
    /**
     * 缓存服务名，当前仅支持默认缓存服务，保持空字符串即可
     *
     * @return 缓存服务名
     */
    String service() default "";

    /**
     * 要删除的缓存键模板，多个以逗号分隔，支持 ${参数名} 占位符
     *
     * @return 缓存键模板
     */
    String keys() default "";

    /**
     * 要失效的缓存标签模板，多个以逗号分隔，标签下登记的缓存键将全部删除
     *
     * @return 缓存标签模板
     */
    String tags() default "";
}
