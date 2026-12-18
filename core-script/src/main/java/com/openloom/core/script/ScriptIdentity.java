package com.openloom.core.script;

/**
 * 脚本代次身份：一条脚本记录的一个内容版本对应一个类加载器代。
 * <p>
 * {@code recordKey} 由表名、记录主键与槽位拼接。槽位用于区分同一记录的多段脚本
 * （如 API 配置的请求脚本与结果分析器）；{@code versionToken} 为空时由执行方以内容指纹兜底。
 *
 * @param recordKey    记录级身份键（表:主键:槽位）
 * @param versionToken 版本标识（版本号或内容指纹），可为空
 */
public record ScriptIdentity(String recordKey, String versionToken) {

    public ScriptIdentity {
        if (recordKey == null || recordKey.isEmpty()) {
            throw new IllegalArgumentException("脚本记录键不能为空");
        }
    }

    /**
     * 构造身份（版本标识为空，由执行方以内容指纹兜底）
     *
     * @param table 脚本所属表名
     * @param id    记录主键
     * @param slot  槽位（同一记录内的脚本段）
     * @return 脚本身份
     */
    public static ScriptIdentity of(String table, Object id, String slot) {
        return of(table, id, slot, null);
    }

    /**
     * 构造身份
     *
     * @param table   脚本所属表名
     * @param id      记录主键
     * @param slot    槽位（同一记录内的脚本段）
     * @param version 版本标识（版本号等），可为空
     * @return 脚本身份
     */
    public static ScriptIdentity of(String table, Object id, String slot, Object version) {
        return new ScriptIdentity(recordKey(table, id, slot), version == null ? null : String.valueOf(version));
    }

    /**
     * 拼接记录级身份键（弃代入口按同一规则拼键）
     *
     * @param table 脚本所属表名
     * @param id    记录主键
     * @param slot  槽位
     * @return 记录级身份键
     */
    public static String recordKey(String table, Object id, String slot) {
        if (table == null || table.isEmpty()) {
            throw new IllegalArgumentException("脚本所属表不能为空");
        }
        if (id == null) {
            throw new IllegalArgumentException("脚本记录主键不能为空");
        }
        if (slot == null || slot.isEmpty()) {
            throw new IllegalArgumentException("脚本槽位不能为空");
        }
        return table + ':' + id + ':' + slot;
    }
}