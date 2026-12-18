package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 目标侧对象摘要：主行哈希 + 每个版本号一个哈希，用于与源侧对比判定差异。
 */
@Data
public class SyncInventoryItem {
    /**
     * 对象类型
     */
    private SyncObjectKind kind;
    /**
     * 对象 ID
     */
    private Long id;
    /**
     * 业务键（同 ID 冲突判定依据）
     */
    private String businessKey;
    /**
     * 展示名称（对象名称，缺失时用业务键）。
     * <p>接收端现状摘要已不再返回该字段（避免把目标环境的对象业务内容交给调用方），
     * 保留字段仅为兼容旧版报文；调用方展示名称应使用源侧本地清单。</p>
     */
    private String name;
    /**
     * 对象摘要（主行内容 + 版本集合 + 从属行集合）
     */
    private String digest;
    /**
     * 版本行摘要（无版本管理的对象为空）
     */
    private List<SyncInventoryVersion> versions = new ArrayList<>();
}
