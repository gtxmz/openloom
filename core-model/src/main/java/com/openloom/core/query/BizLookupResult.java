package com.openloom.core.query;

import java.util.List;
import java.util.Map;

/**
 * 选择器取数结果：在 {@link BizPageResult} 之上附带方案声明的选项形状元数据。
 * <p>运行端（表单/移动端渲染组件）以响应元数据决定渲染与交互，不在组件配置里快照格式与字段映射，
 * 避免方案改动后旧页面继续按过期形状解释数据。</p>
 */
public class BizLookupResult extends BizPageResult {
    /**
     * 选项数据格式：FLAT平面/TREE层级
     */
    private final String optionFormat;
    /**
     * 选项加载方式：PAGED分页/FULL全量/LAZY逐级
     */
    private final String loadMode;
    /**
     * 方案是否声明关键字搜索能力（分页加载恒为 true）
     */
    private final boolean keywordEnabled;

    /**
     * 构造选择器结果
     *
     * @param total          总行数
     * @param data           选项行（平面为选项行列表，层级为根节点列表）
     * @param totalMode      总数语义
     * @param warnings       取数告警
     * @param capabilities   方案能力声明
     * @param optionFormat   选项数据格式
     * @param loadMode       选项加载方式
     * @param keywordEnabled 是否声明关键字搜索能力
     */
    public BizLookupResult(long total, List<Map<String, Object>> data, String totalMode, List<String> warnings,
                           List<String> capabilities, String optionFormat, String loadMode, boolean keywordEnabled) {
        super(total, data, totalMode, warnings, capabilities);
        this.optionFormat = optionFormat;
        this.loadMode = loadMode;
        this.keywordEnabled = keywordEnabled;
    }

    /**
     * 由脚本执行结果组装选择器结果
     *
     * @param result         脚本执行结果
     * @param capabilities   方案能力声明
     * @param optionFormat   选项数据格式
     * @param loadMode       选项加载方式
     * @param keywordEnabled 是否声明关键字搜索能力
     */
    public BizLookupResult(QueryScriptResult result, List<String> capabilities, String optionFormat,
                           String loadMode, boolean keywordEnabled) {
        this(result.getTotal(), result.getRows(), result.getTotalMode(), result.getWarnings(), capabilities,
                optionFormat, loadMode, keywordEnabled);
    }

    /**
     * 获取选项数据格式
     *
     * @return FLAT/TREE
     */
    public String getOptionFormat() {
        return optionFormat;
    }

    /**
     * 获取选项加载方式
     *
     * @return PAGED/FULL/LAZY
     */
    public String getLoadMode() {
        return loadMode;
    }

    /**
     * 是否声明关键字搜索能力
     *
     * @return true 表示支持按关键字搜索
     */
    public boolean isKeywordEnabled() {
        return keywordEnabled;
    }
}
