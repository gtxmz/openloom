package com.openloom.common.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 缓存注解，缓存方法执行结果，缓存命中时不再执行业务方法。
 * <p>
 * 仅对由容器托管的类生效（通过 AOP 拦截），类内部自调用不会触发拦截。
 * <p>
 * 使用约束：
 * <ul>
 *     <li>键与标签在方法执行前按入参求值；{@link CachePut}、{@link CacheRemove} 在方法成功后求值
 *         （可用 {@code ${.field}} 引用返回值）；同一方法混用多个缓存注解时执行序与回填序相反，属禁止用法；</li>
 *     <li>返回值为 null 的结果不缓存；</li>
 *     <li>返回值经 JSON 序列化往返存储，Map 与泛型容器存在 {@code Long→Integer} 等类型漂移，
 *         命中与未命中的返回值可能不完全一致，精度敏感场景请自行转为字符串；</li>
 *     <li>同一节点内跨 Bean 同键互调（A 的 @Cache 方法内部调用 B 的同键 @Cache 方法）会因节点锁不可重入而自等待死锁，
 *         同键调用必须收敛在同一调用链层。</li>
 * </ul>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Cache {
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
     * 缓存键模板，支持 ${参数名} 占位符，不能包含逗号；为空时按类名、方法名与入参自动生成
     *
     * @return 缓存键模板
     */
    String key() default "";

    /**
     * 缓存标签模板，多个以逗号分隔；写方法通过 {@link CacheRemove#tags()} 按标签批量失效
     *
     * @return 缓存标签模板
     */
    String tags() default "";
}
