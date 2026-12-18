package com.openloom.core.service.bizDesign;

/**
 * 内容型字段标记的维护（真源是视图 schema/overrides 里的组件-字段绑定，
 * 标记落在 {@code sys_biz_data_model_field.content_kind}）
 */
public interface IBizContentKindService {
    /**
     * 按视图的组件字段绑定反推并置位内容标记（在视图保存事务内调用，与引用表重建同点同事务）
     * <p>只对本业务模型下的 TEXT/LONG_TEXT 字段打标；标记单调置位（仅在 content_kind 为 null 时写入），
     * 同字段被 HTML 与 Markdown 两类组件同时绑定时 HTML 优先（净化更严侧先落）。</p>
     *
     * @param businessId 视图所属业务ID（为 null 时直接返回）
     * @param schema     视图页面结构JSON（可为 null）
     * @param overrides  普通视图增量覆盖JSON（可为 null）
     */
    void markForView(Long businessId, String schema, String overrides);

    /**
     * 全量回填所有视图（含历史版本）的内容标记（游标分批扫描，单行失败不中断整体）
     * <p>部署后存量视图补标与注册表扩展后的补偿入口，由 {@code /bizDesign/rebuildViewRefs} 触发。</p>
     */
    void markAll();
}
