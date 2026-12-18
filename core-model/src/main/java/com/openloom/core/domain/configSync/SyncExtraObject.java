package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 目标侧多出的对象：源侧全量清单中不存在，镜像同步时将删除。
 */
@Data
public class SyncExtraObject {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象类型中文名
     */
    private String kindLabel;
    /**
     * 对象 ID
     */
    private Long id;
    /**
     * 业务键（展示用）
     */
    private String businessKey;

    /**
     * 构造多出对象
     *
     * @param kind        对象类型
     * @param id          对象 ID
     * @param businessKey 业务键
     * @return 多出对象
     */
    public static SyncExtraObject of(SyncObjectKind kind, Long id, String businessKey) {
        var item = new SyncExtraObject();
        item.setKind(kind);
        item.setKindLabel(kind == null ? null : kind.getLabel());
        item.setId(id);
        item.setBusinessKey(businessKey);
        return item;
    }
}
