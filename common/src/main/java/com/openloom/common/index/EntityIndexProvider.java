package com.openloom.common.index;

import java.util.List;

/**
 * 编译期索引提供者：由 openloom-apt 在接入模块生成实现类，运行时经 {@link EntityIndexRegistry} 以
 * ServiceLoader 方式发现。
 * <p>实现类只包含字符串/记录常量，不得在静态初始化中引用实体类；未接入处理器的模块不提供实现，
 * 运行期消费方按原有反射口径兜底。</p>
 */
public interface EntityIndexProvider {

    /**
     * 索引协议版本：新增/变更索引语义时递增，运行期忽略不匹配的 provider
     */
    int PROTOCOL_VERSION = 1;

    /**
     * 模块标识（通常为 Maven artifactId），用于日志与冲突诊断
     *
     * @return 模块标识
     */
    String moduleId();

    /**
     * 索引协议版本
     *
     * @return 生成该索引的协议版本
     */
    default int protocolVersion() {
        return PROTOCOL_VERSION;
    }

    /**
     * 模块内全部实体类名（binary name）
     *
     * @return 实体类名清单
     */
    default List<String> entityNames() {
        return List.of();
    }

    /**
     * 模块内全部加密列描述
     *
     * @return 加密列描述清单
     */
    default List<EncryptedColumnSpec> encryptedColumns() {
        return List.of();
    }

    /**
     * 加密列描述是否覆盖全部实体；false 时运行期需按实体名清单反射兜底
     *
     * @return 覆盖全部实体返回 true
     */
    default boolean encryptedColumnsComplete() {
        return false;
    }
}
