package com.openloom.core.service.impl.bizData;

import com.openloom.core.utils.FieldTokenCipher;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AesUtils;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 业务数据模型加密字段的统一加解密汇聚点（动态业务表无实体类、读写全程走 easy-query Map API，
 * 框架注解加密机制按类建元数据对其不生效，故在 Map 层手工实现）。
 * <p><b>写入侧</b>：BizDataService 各物理写点（save/updateDataRow/子表 upsert/系统代创建/批量拆分/映射同步）
 * 在 diff 与暂存计算之后、落库之前调 {@link #encryptRow}——变更日志与业务脚本因此保持明文语义。
 * <b>读取侧</b>：各读出口（page/getDetail/readDataRow/querySubRows/fillSubRows/fillObjectRefs/searchOptions）
 * 在 Clob 归一化之后调 {@link #decryptRow}/{@link #decryptRows}。</p>
 * <p><b>加密方式</b>（字段元数据 encrypt_type 列，取值见 {@link EncryptType}）：
 * {@link EncryptType#AES} 为 AesUtils base64 密文（ECB/GCM 由 open-loom.aes.mode 分发，与 AESEncryptionStrategy
 * 同源），不支持任何搜索条件与排序；{@link EncryptType#TOKEN} 为 {@link FieldTokenCipher} 字符级 token 密文
 * （每码点 5 字符 base36 token、{@code -} 分隔），密文长度上界 = 明文码点数 × {@link #ENCRYPT_LENGTH_RATIO}，
 * 模糊搜索按 {@link #likePattern} 生成对称 pattern（任意长度均精确命中）。</p>
 * <p><b>方式切换语义</b>：可随时切换但切换不处理存量数据——切换后存量数据解密失败直接报错（指引人工处理），
 * 不做双读/迁移兜底；空串与 null 不加密原样读写（两种方式同口径）。</p>
 */
public class FieldEncryptor {

    private FieldEncryptor() {
    }

    /**
     * Token 密文膨胀系数：每个码点编码为 5 字符 token 加 1 个分隔符，密文长 = 6n-1 ≤ 6n，
     * 明文码点数 × 本系数 = 密文长度上界（DDL 扩容与测试断言共用，与 {@link FieldTokenCipher} 格式同步维护）
     */
    public static final int ENCRYPT_LENGTH_RATIO = 6;

    /**
     * 加密列物理长度（DDL 扩容口径：明文逻辑长 × 密文膨胀上界，按加密方式换算）
     * <p>AES 上界推导：每字符 UTF-8 最大 4 字节 → 明文 b ≤ 4len；GCM 密文 = b + 28 字节（12B IV + 16B 认证标签）
     * 恒覆盖 ECB（(⌊b/16⌋+1)×16 ≤ b+16）；base64 编长 4×⌈C/3⌉ → 4×⌈(4len+28)/3⌉，
     * 单一公式覆盖 ECB/GCM，行为不随 open-loom.aes.mode 变化</p>
     *
     * @param len         明文逻辑长度（已钳制到业务类型上限）
     * @param encryptType 加密方式
     * @return 物理列长度（NONE 原样返回）
     */
    public static int columnLength(int len, EncryptType encryptType) {
        return switch (encryptType) {
            case NONE -> len;
            case TOKEN -> len * ENCRYPT_LENGTH_RATIO;
            case AES -> 4 * Math.ceilDiv(4 * len + 28, 3);
        };
    }

    /**
     * 加密列物理长度逆向折算（{@link #columnLength} 的逆运算）：物理列长 → 明文逻辑长，
     * 用于系统平台加密列的字段行长度归一（字段行存明文口径、物理列按密文口径，两侧比对不产生虚假差异）。
     * <p>TOKEN 为纯乘法（物理长 = 明文长 × {@link #ENCRYPT_LENGTH_RATIO}），整除即自洽；
     * AES 按 P=4×⌈(4len+28)/3⌉ 推候选 len 后以 {@link #columnLength} 正向回验（膨胀非双射，
     * 回验不过一律判 -1），保证折算值往返自洽、不产出半截推测值</p>
     *
     * @param physicalLength 物理列长度（密文口径）
     * @param encryptType    加密方式
     * @return 明文逻辑长度；NONE 原样返回；物理长不符合该方式的膨胀口径时返回 -1（调用方 fail-open 不动原值）
     */
    public static int plainColumnLength(int physicalLength, EncryptType encryptType) {
        if (encryptType == EncryptType.NONE) {
            return physicalLength;
        }
        if (physicalLength <= 0) {
            return -1;
        }
        if (encryptType == EncryptType.TOKEN) {
            return physicalLength % ENCRYPT_LENGTH_RATIO == 0 ? physicalLength / ENCRYPT_LENGTH_RATIO : -1;
        }
        //AES：base64 编长使物理长必为 4 的倍数；候选 len 下取整后用正向公式回验（膨胀非双射，回验不过即非法）
        if (physicalLength % 4 != 0) {
            return -1;
        }
        var candidate = (3 * (physicalLength / 4) - 28) / 4;
        return candidate > 0 && columnLength(candidate, EncryptType.AES) == physicalLength ? candidate : -1;
    }

    /**
     * 加密整行数据（按字段标记就地替换，键为 fieldKey；按各字段的加密方式分派 AES/TOKEN）
     *
     * @param fields 字段元数据集合（可为 null/空）
     * @param row    行数据（可为 null/空；null 与空串值跳过，非加密列不动）
     */
    public static void encryptRow(Collection<SysBizDataModelFieldEntity> fields, Map<String, Object> row) {
        encryptRow(null, null, null, fields, row);
    }

    /**
     * 解密整行数据（按字段标记就地替换）；解密失败抛业务错误（指引人工处理存量数据），不原样透传
     *
     * @param fields 字段元数据集合（可为 null/空）
     * @param row    行数据（可为 null/空；null 与非法形态值跳过，非加密列不动）
     */
    public static void decryptRow(Collection<SysBizDataModelFieldEntity> fields, Map<String, Object> row) {
        decryptRow(null, null, null, fields, row);
    }

    /**
     * 解密多行数据（逐行按字段标记解密）
     *
     * @param fields 字段元数据集合（可为 null/空）
     * @param rows   数据行列表（可为 null/空）
     */
    public static void decryptRows(Collection<SysBizDataModelFieldEntity> fields, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (var row : rows) {
            decryptRow(null, null, null, fields, row);
        }
    }

    /**
     * 加密列字典（查询算子/排序守卫/子表链路用）：fieldKey → 加密方式，仅收录非 NONE 字段
     *
     * @param fields 字段元数据集合（可为 null/空）
     * @return 加密列 fieldKey 到方式的映射（保持字段顺序定义；null/未知方式按 NONE 不收；无加密列返回空 Map）
     */
    public static Map<String, EncryptType> encryptTypes(Collection<SysBizDataModelFieldEntity> fields) {
        if (fields == null || fields.isEmpty()) {
            return Map.of();
        }
        var types = new LinkedHashMap<String, EncryptType>();
        for (var field : fields) {
            var encryptType = EncryptType.from(field.getEncryptType());
            if (encryptType.encrypted()) {
                types.put(field.getFieldKey(), encryptType);
            }
        }
        return types;
    }

    /**
     * 加密模糊搜索词生成 like 对称 pattern：剥去首尾 {@code %} 后整体加密，再按原样回补通配符；
     * 字符级 token 密文下任意长度（含单字符、单 emoji）搜索均精确命中，无最小长度限制。
     * AES 方式不可达本入口（查询算子侧全量拦截）
     *
     * @param needle 搜索词（可含首尾 {@code %}，null/空 或仅 {@code %} 返回 null 表示不过滤）
     * @return {@code %}密文{@code %} 形态的 like pattern（无通配符时即等值匹配）；空词返回 null
     */
    public static String likePattern(String needle) {
        return likePattern(FieldTokenCipher.getInstance(), needle);
    }

    /**
     * 单值加密（公共入口，Token 方式专用：查询算子侧 AES 不可达；密钥未配置时 fail-fast）
     *
     * @param fieldKey  字段键（仅用于错误定位）
     * @param plaintext 明文
     * @return 密文
     */
    public static String encryptValue(String fieldKey, String plaintext) {
        return encryptValue(FieldTokenCipher.getInstance(), fieldKey, plaintext);
    }

    /**
     * 单值解密（公共入口，Token 方式专用）；失败（存量明文/密钥不匹配）抛业务错误，指引人工处理
     *
     * @param fieldKey   字段键
     * @param ciphertext 密文
     * @return 明文
     * @throws ArgumentException 解密失败时抛出
     */
    public static String decryptValue(String fieldKey, String ciphertext) {
        return decryptValue(FieldTokenCipher.getInstance(), fieldKey, ciphertext);
    }

    /**
     * 按加密列字典加密行内值（子表链路只有列名字典、无字段元数据实体的场景用；null 与空串值跳过）
     *
     * @param encryptTypes 加密列字典（fieldKey → 方式，可为 null/空）
     * @param row          行数据（可为 null/空）
     */
    public static void encryptColumns(Map<String, EncryptType> encryptTypes, Map<String, Object> row) {
        encryptColumns(null, null, null, encryptTypes, row);
    }

    /**
     * 单值加密（包级可见供测试注入密码器，公共入口固定用 {@link FieldTokenCipher} 单例）
     *
     * @param cipher    密码器
     * @param fieldKey  字段键（仅用于错误定位）
     * @param plaintext 明文
     * @return 密文
     */
    static String encryptValue(FieldTokenCipher cipher, String fieldKey, String plaintext) {
        return cipher.encrypt(plaintext);
    }

    /**
     * 单值解密（Token 方式）；失败（存量明文/密钥不匹配）抛业务错误，不含密文内容
     *
     * @param cipher     密码器
     * @param fieldKey   字段键
     * @param ciphertext 密文
     * @return 明文
     * @throws ArgumentException 解密失败时抛出
     */
    static String decryptValue(FieldTokenCipher cipher, String fieldKey, String ciphertext) {
        try {
            return cipher.decrypt(ciphertext);
        } catch (RuntimeException e) {
            throw new ArgumentException("加密字段[" + fieldKey + "]解密失败：可能是加密方式开启或切换前写入的存量数据、或密钥不匹配，请人工处理该字段历史数据");
        }
    }

    /**
     * 单值加密（按加密方式分派的核心：AES 走 AesUtils、TOKEN 走 token 密码器；null/空串原样返回）
     *
     * @param tokenCipher Token 密码器（null 惰性取 {@link FieldTokenCipher#getInstance()}）
     * @param aesPwd      AES 密码（null 走配置 open-loom.aes.pwd；与 aesGcm 成对供测试注入显式值）
     * @param aesGcm      AES 是否 GCM 模式（null 走配置 open-loom.aes.mode）
     * @param encryptType 加密方式
     * @param fieldKey    字段键（仅用于错误定位）
     * @param plaintext   明文
     * @return 密文
     */
    static String encryptValue(FieldTokenCipher tokenCipher, String aesPwd, Boolean aesGcm,
                               EncryptType encryptType, String fieldKey, String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        return switch (encryptType) {
            case NONE -> plaintext;
            case AES -> aesEncrypt(aesPwd, aesGcm, fieldKey, plaintext);
            case TOKEN -> (tokenCipher != null ? tokenCipher : FieldTokenCipher.getInstance()).encrypt(plaintext);
        };
    }

    /**
     * 单值解密（按加密方式分派的核心；AES/TOKEN 解密失败均抛业务错误带"请人工处理"）
     *
     * @param tokenCipher Token 密码器（null 惰性取 {@link FieldTokenCipher#getInstance()}）
     * @param aesPwd      AES 密码（null 走配置 open-loom.aes.pwd；与 aesGcm 成对供测试注入显式值）
     * @param aesGcm      AES 是否 GCM 模式（null 走配置 open-loom.aes.mode）
     * @param encryptType 加密方式
     * @param fieldKey    字段键（仅用于错误定位）
     * @param ciphertext  密文
     * @return 明文
     * @throws ArgumentException 解密失败时抛出
     */
    static String decryptValue(FieldTokenCipher tokenCipher, String aesPwd, Boolean aesGcm,
                               EncryptType encryptType, String fieldKey, String ciphertext) {
        if (ciphertext == null || ciphertext.isEmpty()) {
            return ciphertext;
        }
        return switch (encryptType) {
            case NONE -> ciphertext;
            case AES -> aesDecrypt(aesPwd, aesGcm, fieldKey, ciphertext);
            case TOKEN -> decryptValue(tokenCipher != null ? tokenCipher : FieldTokenCipher.getInstance(),
                    fieldKey, ciphertext);
        };
    }

    /**
     * 加密整行数据（接收注入参数的包级变体，供测试注入固定密钥；生产公共路径传 null 走默认单例与配置）
     *
     * @param tokenCipher Token 密码器（null 惰性取单例）
     * @param aesPwd      AES 密码（null 走配置）
     * @param aesGcm      AES 是否 GCM 模式（null 走配置）
     * @param fields      字段元数据集合
     * @param row         行数据
     */
    static void encryptRow(FieldTokenCipher tokenCipher, String aesPwd, Boolean aesGcm,
                           Collection<SysBizDataModelFieldEntity> fields, Map<String, Object> row) {
        if (fields == null || fields.isEmpty() || row == null || row.isEmpty()) {
            return;
        }
        for (var field : fields) {
            var encryptType = EncryptType.from(field.getEncryptType());
            if (!encryptType.encrypted()) {
                continue;
            }
            var value = row.get(field.getFieldKey());
            if (value == null) {
                continue;
            }
            row.put(field.getFieldKey(), encryptValue(tokenCipher, aesPwd, aesGcm, encryptType,
                    field.getFieldKey(), String.valueOf(value)));
        }
    }

    /**
     * 解密整行数据（接收注入参数的包级变体，供测试注入固定密钥；生产公共路径传 null 走默认单例与配置）
     *
     * @param tokenCipher Token 密码器（null 惰性取单例）
     * @param aesPwd      AES 密码（null 走配置）
     * @param aesGcm      AES 是否 GCM 模式（null 走配置）
     * @param fields      字段元数据集合
     * @param row         行数据
     */
    static void decryptRow(FieldTokenCipher tokenCipher, String aesPwd, Boolean aesGcm,
                           Collection<SysBizDataModelFieldEntity> fields, Map<String, Object> row) {
        if (fields == null || fields.isEmpty() || row == null || row.isEmpty()) {
            return;
        }
        for (var field : fields) {
            var encryptType = EncryptType.from(field.getEncryptType());
            if (!encryptType.encrypted()) {
                continue;
            }
            if (!(row.get(field.getFieldKey()) instanceof String ciphertext)) {
                continue;
            }
            row.put(field.getFieldKey(), decryptValue(tokenCipher, aesPwd, aesGcm, encryptType,
                    field.getFieldKey(), ciphertext));
        }
    }

    /**
     * 按加密列字典加密行内值（接收注入参数的包级变体，供测试注入固定密钥）
     *
     * @param tokenCipher  Token 密码器（null 惰性取单例）
     * @param aesPwd       AES 密码（null 走配置）
     * @param aesGcm       AES 是否 GCM 模式（null 走配置）
     * @param encryptTypes 加密列字典
     * @param row          行数据
     */
    static void encryptColumns(FieldTokenCipher tokenCipher, String aesPwd, Boolean aesGcm,
                               Map<String, EncryptType> encryptTypes, Map<String, Object> row) {
        if (encryptTypes == null || encryptTypes.isEmpty() || row == null || row.isEmpty()) {
            return;
        }
        for (var entry : encryptTypes.entrySet()) {
            var value = row.get(entry.getKey());
            if (value == null) {
                continue;
            }
            row.put(entry.getKey(), encryptValue(tokenCipher, aesPwd, aesGcm, entry.getValue(),
                    entry.getKey(), String.valueOf(value)));
        }
    }

    /**
     * like pattern 生成（接收密码器实例的包级变体，供测试注入固定密钥）
     *
     * @param cipher   密码器
     * @param needle   搜索词
     * @return like pattern；空词返回 null
     */
    static String likePattern(FieldTokenCipher cipher, String needle) {
        if (needle == null || needle.isEmpty()) {
            return null;
        }
        var core = needle;
        var prefix = core.startsWith("%");
        var suffix = core.endsWith("%");
        if (prefix) {
            core = core.substring(1);
        }
        if (suffix && !core.isEmpty()) {
            core = core.substring(0, core.length() - 1);
        }
        if (core.isEmpty()) {
            return null;
        }
        var encrypted = encryptValue(cipher, "like", core);
        return (prefix ? "%" : "") + encrypted + (suffix ? "%" : "");
    }

    /**
     * AES 加密（与 {@link com.openloom.core.strategy.AESEncryptionStrategy} 同口径：ECB/GCM 由 open-loom.aes.mode 分发）
     *
     * @param pwd       密码（null 走配置 open-loom.aes.pwd）
     * @param gcm       是否 GCM 模式（null 走配置 open-loom.aes.mode）
     * @param fieldKey  字段键（仅用于错误定位）
     * @param plaintext 明文
     * @return base64 密文
     */
    @SuppressWarnings("deprecation")
    private static String aesEncrypt(String pwd, Boolean gcm, String fieldKey, String plaintext) {
        try {
            if (pwd == null) {
                return AesUtils.isGcmMode()
                        ? AesUtils.encryptToBase64Gcm(plaintext)
                        : AesUtils.encryptToBase64(plaintext);
            }
            return gcm
                    ? AesUtils.encryptToBase64Gcm(plaintext, pwd)
                    : AesUtils.encryptToBase64(plaintext, pwd);
        } catch (Exception e) {
            throw new RuntimeException("加密字段[" + fieldKey + "]AES加密失败：" + e.getMessage(), e);
        }
    }

    /**
     * AES 解密（失败抛业务错误：存量明文/其他方式密文/密钥或 open-loom.aes.mode 不匹配，指引人工处理）
     *
     * @param pwd        密码（null 走配置 open-loom.aes.pwd）
     * @param gcm        是否 GCM 模式（null 走配置 open-loom.aes.mode）
     * @param fieldKey   字段键（仅用于错误定位）
     * @param ciphertext base64 密文
     * @return 明文
     * @throws ArgumentException 解密失败时抛出
     */
    @SuppressWarnings("deprecation")
    private static String aesDecrypt(String pwd, Boolean gcm, String fieldKey, String ciphertext) {
        try {
            if (pwd == null) {
                return AesUtils.isGcmMode()
                        ? AesUtils.decryptFormBase64Gcm(ciphertext)
                        : AesUtils.decryptFormBase64(ciphertext);
            }
            return gcm
                    ? AesUtils.decryptFormBase64Gcm(ciphertext, pwd)
                    : AesUtils.decryptFormBase64(ciphertext, pwd);
        } catch (Exception e) {
            throw new ArgumentException("加密字段[" + fieldKey + "]解密失败：可能是加密方式开启或切换前写入的存量数据、密钥或 open-loom.aes.mode 配置不匹配，请人工处理该字段历史数据");
        }
    }

}
