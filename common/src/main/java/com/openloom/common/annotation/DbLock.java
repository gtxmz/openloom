package com.openloom.common.annotation;

import com.openloom.common.constant.LockConfig;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 数据库行锁注解：在单个数据库事务内通过 {@code SELECT ... FOR UPDATE} 锁定 sys_db_lock 表中对应行，
 * 业务事务提交或回滚时由数据库自动释放，为“同主库、短事务”场景提供强一致互斥。
 * 与 {@link Lock} 互斥：需要高并发、长临界区或跨数据源的场景请继续使用 {@link Lock}。
 *
 * <h3>使用要求——编译期可校验（违反则由 apt 模块的 DbLockProcessor 报错，编译失败）</h3>
 * <ul>
 *   <li>只能标注在 public 的非 static、非 final、非 abstract 实例方法上；</li>
 *   <li>所在类不能是 final，不能是接口/枚举/注解类型；</li>
 *   <li>方法及其所在类上不得同时存在 {@code @Lock}；</li>
 *   <li>方法及所在类上的 {@code @Transaction} 传播策略不得为 requires_new、not_supported、never；</li>
 *   <li>{@link #value()} 必填且不能为空白，字符串长度不超过 200（最终租户前缀拼接后的锁 key 不超过 255）；</li>
 *   <li>{@link #value()} 与 {@link #name()} 中的占位符必须形如 {@code ${userId}} 或 {@code ${user.id}}
 *       （仅允许字母、数字、下划线、点，且成对闭合）；</li>
 *   <li>{@link #name()} 字符串长度不超过 128。</li>
 * </ul>
 *
 * <h3>使用要求——运行期生效（由拦截器/服务兜底校验或调用方遵守）</h3>
 * <ul>
 *   <li>必须通过容器管理的代理对象调用；同类内部 this 调用不经过代理，注解不生效；</li>
 *   <li>仅支持默认主数据源（master），不支持动态数据源；仅支持 MySQL、H2、PostgreSQL/Kingbase、Oracle/达梦、SQLServer，
 *       其它数据库（SQLite、ClickHouse、DuckDB 等）调用即抛异常；</li>
 *   <li>同一事务内重复对同一锁 key 加锁可重入；禁止在方法内使用新事务（requires_new）或新线程对同一 key 再次加锁，否则会自阻塞直至超时；</li>
 *   <li>锁 key 自动追加租户前缀：sys_ 开头的 key 为全局锁；其余按当前租户隔离；无租户上下文按 sys 处理；</li>
 *   <li>仅支持独占锁；等待锁期间占用一个数据库连接（Hikari 连接池），只适用于短事务，不应用于高并发热点 key 或长临界区；</li>
 *   <li>等待超时（{@link #time()} 秒）抛出 {@link com.openloom.common.exception.LockTimeoutException}；
 *       业务异常导致事务回滚并自动释放行锁。</li>
 * </ul>
 *
 * <p>示例：{@code @DbLock(value = "biz_data:edit:${id}", name = "业务单据", time = 3)}</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface DbLock {
    /**
     * 锁 key，支持函数入参及其属性的占位符，例如 biz_data:edit:${id}、biz_data:edit:${dto.id}
     */
    String value();

    /**
     * 业务名，用于锁等待超时提示；为空时提示中使用锁 key
     */
    String name() default "";

    /**
     * 等待数据库行锁的超时秒数，超过该时间仍无法获取则抛出锁等待超时异常；小于或等于 0 表示一直等待
     */
    int time() default (int) LockConfig.DEFAULT_TIME;
}
