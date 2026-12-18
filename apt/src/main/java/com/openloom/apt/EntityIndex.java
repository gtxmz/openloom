package com.openloom.apt;

/**
 * 平台实体索引约定：定义 openloom-apt 编译期生成类与运行期索引协议的相关常量。
 * <p>索引类由 {@link EntityIndexProcessor} 扫描标注 @Table 的实体类生成，实现
 * {@code com.openloom.common.index.EntityIndexProvider}，同时保留实体名清单（ENTITY_NAMES）、
 * 平台加密列描述（ENCRYPTED_COLUMNS）、完整性标记（ENCRYPTED_COLUMNS_COMPLETE）等静态常量；
 * 经 javac 标准注解处理链路参与同模块编译，并经 {@code META-INF/services} 注册供运行期
 * EntityIndexRegistry 发现。未接入处理器的模块不生成任何索引，行为保持不变。</p>
 */
public final class EntityIndex {

    /**
     * 运行期索引提供者接口全限定名
     */
    public static final String PROVIDER_INTERFACE = "com.openloom.common.index.EntityIndexProvider";

    /**
     * ServiceLoader 注册文件路径（生成到模块 CLASS_OUTPUT）
     */
    public static final String SERVICE_FILE = "META-INF/services/" + PROVIDER_INTERFACE;

    /**
     * 索引数据快照路径（生成到模块 CLASS_OUTPUT）：供增量编译合并，避免 IDE 清理生成源码后实体清单缩水
     */
    public static final String INDEX_DATA_FILE = "META-INF/openloom/entity-index.dat";

    /**
     * 生成类全限定名选项（-Aopenloom.index.class）
     */
    public static final String CLASS_OPTION = "openloom.index.class";

    /**
     * 模块标识选项（-Aopenloom.index.module，通常为 artifactId）
     */
    public static final String MODULE_OPTION = "openloom.index.module";

    /**
     * 未显式配置生成类名时的默认全限定名；接入模块应配置唯一类名，避免多模块并包冲突
     */
    public static final String DEFAULT_GENERATED_CLASS_NAME = "com.openloom.apt.generated.OpenloomEntityIndex";

    /**
     * 旧版生成类全限定名：openloom-core 显式沿用，保持既有引用与单测不变
     */
    public static final String LEGACY_GENERATED_CLASS_NAME = "com.openloom.core.service.impl.PlatformEntityIndex";

    /**
     * 生成类全限定名（兼容旧引用，等价于 {@link #LEGACY_GENERATED_CLASS_NAME}）
     */
    public static final String GENERATED_CLASS_NAME = LEGACY_GENERATED_CLASS_NAME;

    private EntityIndex() {
    }
}
