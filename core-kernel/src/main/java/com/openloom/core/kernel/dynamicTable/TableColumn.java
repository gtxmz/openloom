package com.openloom.core.kernel.dynamicTable;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 表字段注解：声明字段映射为表列时的定义，弥补 easy-query @Column 的 dbType 只能写死单库类型、无法跨库的不足
 * 仅标注了本注解的字段参与 {@link com.openloom.core.service.impl.schema.DynamicTableFacade} 的实体建表/补列，无注解字段不进表
 * 类型二选一：kind 指定语义类型（由 {@link DynamicDatabase} 按方言跨库翻译）；dbType 写死物理类型（优先于 kind）
 * 未指定的属性回落取字段上 easy-query @Column 的对应属性（name→value、dbType、length、scale 取正值、notNull→!nullable、primaryKey、comment、defaultValue→dbDefault），仍无值时用内置默认
 * 其中 notNull/primaryKey 为三态 {@link BoolDefault}：显式 TRUE/FALSE 直接生效（显式 FALSE 可阻止回落），DEFAULT 才回落
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface TableColumn {

    /**
     * 列名
     *
     * @return 列名，为空则依次取 easy-query @Column 的 value、按数据源配置的 NameConversion 转换的字段名（未配置时与字段名一致）
     */
    String name() default "";

    /**
     * 语义列类型（跨库翻译）
     *
     * @return 语义列类型，默认 AUTO 表示未指定
     */
    DynamicColumnKind kind() default DynamicColumnKind.AUTO;

    /**
     * 写死物理列类型
     *
     * @return 物理类型字符串（如 "geometry"），非空时优先于 {@link #kind()}
     */
    String dbType() default "";

    /**
     * 长度/精度
     * 加密列（标注 easy-query @Encryption）该值为明文长度：物理列长按加密策略自动放大
     * （AES base64 上界 / Token 6 倍，见 FieldEncryptor.columnLength），放大后超方言 varchar 上限时自动降级长文本；
     * 写死 dbType 的列不参与放大
     *
     * @return STRING=长度（加密列为明文长度）；DECIMAL=精度p；DATETIME=小数秒精度；-1 表示未指定
     */
    int length() default -1;

    /**
     * 小数位
     *
     * @return 仅 DECIMAL 使用：小数位s；-1 表示未指定
     */
    int scale() default -1;

    /**
     * 是否非空（三态）
     *
     * @return TRUE=生成 not null 约束；FALSE=显式不加约束（阻止回落）；DEFAULT=未指定，@Column 的 nullable=false 时回落为非空
     */
    BoolDefault notNull() default BoolDefault.DEFAULT;

    /**
     * 是否主键（三态）
     *
     * @return TRUE=列为主键；FALSE=显式非主键（阻止回落）；DEFAULT=未指定，回落取 @Column 的 primaryKey
     */
    BoolDefault primaryKey() default BoolDefault.DEFAULT;

    /**
     * 列注释
     *
     * @return 列注释，可为空
     */
    String comment() default "";

    /**
     * 列默认值（建表与补列时拼接进 DDL 的 SQL 字面量，原样输出，调用方保证方言合法）
     * 示例：字符串写 "'0'"、数值写 "0"、空串写 "''"、时间函数写 "CURRENT_TIMESTAMP"
     * 未声明时回落 @Column.dbDefault；建表与补列生效，存量表已有列不做追改
     * 加密列的默认值是物理列字面量，慎用（业务写入仍按加密策略转换）
     *
     * @return DDL 默认值字面量，空串表示未声明
     */
    String defaultValue() default "";
}
