package com.openloom.common.index;

/**
 * 编译期加密列描述：实体字段上 {@code @Encryption} 策略可映射为 AES/TOKEN 的列。
 * <p>加密方式使用字符串而非 core 的枚举，避免 openloom-common 反向依赖 openloom-core；运行期消费方负责转换。</p>
 *
 * @param entityName         实体类 binary name
 * @param tableName          物理表名
 * @param fieldName          实体字段名
 * @param explicitColumnName 显式列名（注解声明）；为空表示运行期按 NameConversion 由字段名解析
 * @param encryptType        加密方式（AES/TOKEN）
 * @param plainLength        实体声明的明文长度；未声明为 null
 */
public record EncryptedColumnSpec(String entityName, String tableName, String fieldName,
                                  String explicitColumnName, String encryptType, Integer plainLength) {
}
