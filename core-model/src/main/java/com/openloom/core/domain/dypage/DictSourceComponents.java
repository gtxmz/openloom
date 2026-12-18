package com.openloom.core.domain.dypage;

import java.util.Set;

/**
 * 具备「选项数据来源」能力的组件类型白名单。
 *
 * <p>与前端框架包 {@code src/components/designer/components/formComponents.ts} 中调用
 * {@code optionsDataSourceConfigs(...)} 的物料一一对应（select / radio / checkbox / cascader /
 * treeSelect / transfer），前端属性面板按同一口径判定「绑定字段后是否锁定数据来源」；
 * 后端 schema 字典补全只认这些类型，避免普通组件上同名的 modelFieldId 也被写成字典来源。</p>
 *
 * <p>新增具备选项来源能力的物料时，前端的 {@code propConfigs} 与这里的集合必须同步修改，
 * 否则会出现「设计器锁定但运行时未按字段字典补全」的口径分裂。</p>
 */
public final class DictSourceComponents {
    /**
     * 具备选项数据来源能力的组件类型集合
     */
    private static final Set<String> TYPES = Set.of("select", "radio", "checkbox", "cascader", "treeSelect", "transfer");

    private DictSourceComponents() {
    }

    /**
     * 判断组件类型是否具备选项数据来源能力
     *
     * @param type 组件类型（schema 节点上的 type 值）
     * @return 命中白名单返回 true；null 或未登记类型返回 false
     */
    public static boolean isDictSource(String type) {
        return type != null && TYPES.contains(type);
    }
}
