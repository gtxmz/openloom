package com.openloom.core.domain.configSync;

import lombok.Data;

/**
 * 候选同步对象：清单展示与勾选使用，依赖对象不可单独取消（entry=false 的项强制纳入）。
 */
@Data
public class SyncCandidateDTO {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象类型中文名（后端给文案，避免前后端枚举映射漂移）
     */
    private String kindLabel;
    /**
     * 对象主键 ID
     */
    private Long id;
    /**
     * 展示名称
     */
    private String name;
    /**
     * 业务键（同 ID 冲突判定依据）
     */
    private String businessKey;
    /**
     * 是否用户勾选的入口对象（false=由依赖闭包自动带出）
     */
    private boolean entry;
    /**
     * 当前生效版本号（无版本管理的对象为空）
     */
    private Integer version;
}
