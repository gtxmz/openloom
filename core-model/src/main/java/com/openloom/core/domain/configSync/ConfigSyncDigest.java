package com.openloom.core.domain.configSync;

import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.JsonUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 同步内容摘要（测试区与正式区共用同一口径）。
 * <p>
 * 摘要口径：排除审计字段后按规范化 JSON 计算 sha256，两侧都经 JSON 往返，
 * 消除包装类型与时间格式差异，同一份配置在两区得到同一摘要。
 * <p>
 * 差异判定只依赖摘要本身，不在任何一侧引入状态标记：对象摘要不一致即说明内容不同；
 * 版本行逐版本取摘要，历史版本被改动同样检得出。
 */
@Component
public class ConfigSyncDigest {
    /**
     * 审计字段：不参与摘要（每次写入都会被当前操作者与时间覆盖，不代表配置内容）
     */
    public static final Set<String> AUDIT_FIELDS = Set.of(
            "createTime", "createBy", "createIp", "updateTime", "updateBy", "updateIp");

    @Inject
    private ConfigSyncRowMapper rowMapper;

    /**
     * 行内容摘要（排除审计字段）
     *
     * @param row 行快照
     * @return sha256 摘要
     */
    public String rowDigest(Map<String, Object> row) {
        if (row == null) {
            return "";
        }
        var content = new TreeMap<String, Object>();
        for (var entry : row.entrySet()) {
            if (!AUDIT_FIELDS.contains(entry.getKey())) {
                content.put(entry.getKey(), entry.getValue());
            }
        }
        var roundTrip = JsonUtils.deserialize(JsonUtils.serialize(content), Map.class);
        return HashUtils.sha256(JsonUtils.serialize(roundTrip));
    }

    /**
     * 版本行摘要（与主行同口径；版本号在行内，历史版本被改动同样检得出）
     *
     * @param versionRow 版本行快照
     * @return sha256 摘要
     */
    public String versionDigest(Map<String, Object> versionRow) {
        return rowDigest(versionRow);
    }

    /**
     * 对象摘要：主行 + 版本集合 + 从属行集合
     *
     * @param kind        对象类型
     * @param row         主表行快照
     * @param versionRows 版本行快照（无版本管理传空列表）
     * @param childRows   从属行快照（无从属对象传空列表）
     * @return 对象摘要
     */
    public String objectDigest(SyncObjectKind kind, Map<String, Object> row,
                               List<Map<String, Object>> versionRows,
                               List<Map<String, Object>> childRows) {
        var content = new StringBuilder(rowDigest(row));
        if (kind != null && kind.hasVersions()) {
            //按版本号排序后逐版本取摘要：版本号集合或任一版本内容变化都会改变对象摘要
            var versions = new TreeMap<Integer, String>();
            for (var versionRow : versionRows == null ? List.<Map<String, Object>>of() : versionRows) {
                var version = versionRow.get("version");
                if (version instanceof Number number) {
                    versions.put(number.intValue(), versionDigest(versionRow));
                }
            }
            for (var entry : versions.entrySet()) {
                content.append("|v").append(entry.getKey()).append(':').append(entry.getValue());
            }
        }
        var childKind = childKindOf(kind);
        if (childKind != null && childRows != null && !childRows.isEmpty()) {
            //从属行按业务键排序后逐个取摘要：字段的增删改都会改变父对象摘要
            var children = new TreeMap<String, String>();
            for (var childRow : childRows) {
                children.put(rowMapper.businessKey(childKind, childRow), rowDigest(childRow));
            }
            for (var entry : children.entrySet()) {
                content.append("|c").append(entry.getKey()).append(':').append(entry.getValue());
            }
        }
        return HashUtils.sha256(content.toString());
    }

    /**
     * 取某对象类型的从属对象类型（如数据模型 → 模型字段）
     *
     * @param owner 父对象类型
     * @return 从属对象类型，没有从属对象返回 null
     */
    private SyncObjectKind childKindOf(SyncObjectKind owner) {
        if (owner == null) {
            return null;
        }
        for (var kind : SyncObjectKind.values()) {
            if (kind.isOwned() && kind.getOwner() == owner) {
                return kind;
            }
        }
        return null;
    }
}
