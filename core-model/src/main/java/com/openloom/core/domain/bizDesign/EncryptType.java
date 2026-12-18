package com.openloom.core.domain.bizDesign;

/**
 * 业务数据模型字段的加密方式（对应 sys_biz_data_model_field.encrypt_type）。
 * <p>元数据列以名称字符串存储（与 {@link ContentKind} 同款口径），由平台自身写入；
 * {@link #from(String)} 对 null 与未知值回退 {@link #NONE} 不报错（读取侧容错），
 * 设计侧入参校验用 {@link #isKnown(String)} 严格拦截非法值，防止未知值落库造成「以为已加密实则未加密」。</p>
 * <p>两种加密口径：{@link #AES} 为 AesUtils 的 base64 密文（ECB/GCM 由 open-loom.aes.mode 分发，与
 * AESEncryptionStrategy 同源），一律禁用全部搜索条件与排序，仅支持加密读写；{@link #TOKEN} 为
 * FieldTokenCipher 字符级 token 密文，支持等值与任意长度包含查询、禁用范围查询与排序。
 * 切换加密方式不处理存量数据（平台不提供历史数据搬迁，需人工处理）。</p>
 */
public enum EncryptType {
    /**
     * 不加密
     */
    NONE,
    /**
     * AES 密文（AesUtils base64；ECB/GCM 由 open-loom.aes.mode 分发）：不支持任何搜索条件与排序
     */
    AES,
    /**
     * 字符级 token 密文（FieldTokenCipher）：支持等值与任意长度包含查询，不支持范围查询与排序
     */
    TOKEN;

    /**
     * 库中存储值转枚举，null 与未知值一律按 {@link #NONE} 处理。
     * <p>未知值不报错：加密方式列由平台自身写入，出现未知值说明数据被外部改动，
     * 回退按不加密读写（与读取侧 BizDataService 的容错口径一致）——新增方式值必须先升级本枚举再落库</p>
     *
     * @param value 库中存储的加密方式字符串（可为 null）
     * @return 对应枚举；null、空串或未知值返回 {@link #NONE}
     */
    public static EncryptType from(String value) {
        if (value == null) {
            return NONE;
        }
        return switch (value) {
            case "AES" -> AES;
            case "TOKEN" -> TOKEN;
            default -> NONE;
        };
    }

    /**
     * 严格校验取值合法性（设计侧入参用）：null 视为未传、与 {@link #NONE} 等价
     *
     * @param value 待校验的原始取值（可为 null）
     * @return null 或 NONE/AES/TOKEN 之一返回 true；空串、大小写变体与其他未知值返回 false
     */
    public static boolean isKnown(String value) {
        if (value == null) {
            return true;
        }
        return switch (value) {
            case "NONE", "AES", "TOKEN" -> true;
            default -> false;
        };
    }

    /**
     * 是否启用加密存储
     *
     * @return 非 {@link #NONE} 返回 true
     */
    public boolean encrypted() {
        return this != NONE;
    }
}
