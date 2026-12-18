package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 同步预检的单行结果（预览表逐行展示：对象类型、名称、源 ID、目标状态、差异摘要）。
 */
@Data
public class SyncPreviewItem {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象类型中文名（后端给文案，避免前后端枚举映射漂移）
     */
    private String kindLabel;
    /**
     * 行所属表：main=主表；version=版本表
     */
    private String tableScope;
    /**
     * 行主键 ID（源 ID 即目标 ID）
     */
    private Long id;
    /**
     * 业务键（正式区同 ID 行与本行的身份比对依据）
     */
    private String businessKey;
    /**
     * 展示名称（业务键或对象名称）
     */
    private String name;
    /**
     * 目标状态
     */
    private SyncPreviewStatus status;
    /**
     * 目标状态中文名（后端给文案，避免前后端枚举映射漂移）
     */
    private String statusLabel;
    /**
     * 差异或阻断说明（为空表示无异常）
     */
    private String message;

    /**
     * 构造主表行结果
     *
     * @param kind        对象类型
     * @param id          行主键
     * @param businessKey 业务键
     * @param name        展示名称
     * @param status      目标状态
     * @param message     说明
     * @return 预检行结果
     */
    public static SyncPreviewItem of(SyncObjectKind kind, Long id, String businessKey, String name,
                                     SyncPreviewStatus status, String message) {
        var item = new SyncPreviewItem();
        item.setKind(kind);
        item.setKindLabel(kind == null ? null : kind.getLabel());
        item.setTableScope("main");
        item.setId(id);
        item.setBusinessKey(businessKey);
        item.setName(name);
        item.setStatus(status);
        item.setStatusLabel(status == null ? null : status.getLabel());
        item.setMessage(message);
        return item;
    }

    /**
     * 构造版本表行结果
     *
     * @param kind        对象类型
     * @param id          行主键
     * @param businessKey 业务键（版本行使用「外键 + 版本号」）
     * @param status      目标状态
     * @param message     说明
     * @return 预检行结果
     */
    public static SyncPreviewItem ofVersion(SyncObjectKind kind, Long id, String businessKey,
                                            SyncPreviewStatus status, String message) {
        var item = of(kind, id, businessKey, businessKey, status, message);
        item.setTableScope("version");
        return item;
    }
}
