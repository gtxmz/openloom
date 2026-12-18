package com.openloom.core.domain.bizDesign;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 视图引用信号扫描器：从视图 schema/overrides 的 JSON 结构里收集「用到了哪个数据模型、哪个模型字段、哪些字段名」
 * <p>扫描结果写入反向表 {@link SysBizViewRefEntity}，供「模型/字段被哪些视图引用」查询走索引而不是全表扫 JSON。</p>
 *
 * <p><b>按键名约定收集，不按组件类型枚举。</b>设计器组件会持续新增，按键名收集比维护一份组件清单更耐改；
 * 代价是同名键可能来自无关配置，因此查询结论区分「精确绑定」与「字段名匹配」，后者交人工复核。</p>
 *
 * <p><b>反向表的固有代价：键名约定变更后召回会静默下降。</b>
 * 实时解析 JSON 时，改了约定立刻反映在查询结果上；走反向表后，视图 JSON 不再被实时解析，
 * 新约定产生的信号要等到该视图下次保存才会入表。因此：</p>
 * <ul>
 * <li>新增组件若改用别的键名承载模型ID/字段ID/字段名（例如 {@code dataModelId}），
 * 必须同步在 {@link #walk} 的 switch 里加上该键名；</li>
 * <li>改完必须调用 {@code /bizDesign/rebuildViewRefs} 全量重建，否则已保存视图的新键名信号永远进不了反向表，
 * 表现为「引用查询漏报」而不是报错——漏报会让管理员误判字段无人使用并删除它。</li>
 * </ul>
 */
public class RefSignalScanner {
    private RefSignalScanner() {
    }

    /**
     * 视图 JSON 中扫描出的引用信号（三个集合均不可变）
     *
     * @param modelIds  组件属性里出现的 modelId（数据表格等组件直接绑定的数据模型）
     * @param fieldIds  组件上出现的 modelFieldId（与数据模型节点显式绑定：普通字段为字段ID，子表类组件整表绑定为子模型ID）
     * @param fieldKeys 组件上出现的 field（表单字段名、表格列、查询条件、卡片列表字段等）
     */
    public record RefSignals(Set<String> modelIds, Set<String> fieldIds, Set<String> fieldKeys) {
        public static RefSignals empty() {
            return new RefSignals(Set.of(), Set.of(), Set.of());
        }

        public boolean isEmpty() {
            return modelIds.isEmpty() && fieldIds.isEmpty() && fieldKeys.isEmpty();
        }
    }

    /**
     * 扫描视图的 schema 与 overrides（普通视图的增量结构一并扫描），收集引用信号
     *
     * @param jsons 待扫描的 JSON 文本，可为 null 或空串（跳过）
     * @return 引用信号；超过 {@link SysBizViewRefEntity#MAX_VALUE_LENGTH} 的信号值会被丢弃
     */
    public static RefSignals scanView(String... jsons) {
        var modelIds = new HashSet<String>();
        var fieldIds = new HashSet<String>();
        var fieldKeys = new HashSet<String>();
        if (jsons != null) {
            for (var json : jsons) {
                walk(JsonUtils.deserialize(json), modelIds, fieldIds, fieldKeys);
            }
        }
        return new RefSignals(Collections.unmodifiableSet(modelIds), Collections.unmodifiableSet(fieldIds),
                Collections.unmodifiableSet(fieldKeys));
    }

    /**
     * 深度遍历 JSON 结构，按约定键名收集引用信号
     * <p>只认 {@code modelId}/{@code modelFieldId}/{@code field} 三个键名，且值必须是非空字符串：
     * 数字/布尔/null 一律忽略（模型ID在前端是字符串形态，JSON 里出现数字说明不是设计器写入的绑定值）。
     * 扩大键名范围会提高召回但同样提高误报，而误报的代价是管理员不敢删字段——需要时请先补可信度分级。</p>
     */
    private static void walk(Object node, Set<String> modelIds, Set<String> fieldIds, Set<String> fieldKeys) {
        if (node instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (entry.getValue() instanceof String text && isStorable(text)) {
                    switch (String.valueOf(entry.getKey())) {
                        case "modelId" -> modelIds.add(text);
                        case "modelFieldId" -> fieldIds.add(text);
                        case "field" -> fieldKeys.add(text);
                        default -> {
                        }
                    }
                }
                walk(entry.getValue(), modelIds, fieldIds, fieldKeys);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                walk(item, modelIds, fieldIds, fieldKeys);
            }
        }
    }

    /**
     * 信号值能否落库：非空且不超过 ref_value 列宽
     * <p>超长值直接丢弃而不是截断——截断后的值与任何真实字段名都不相等，留着只是占行；
     * 丢弃同样会漏报，但字段名超过64个字符的模型本身就不该存在，真出现了应当由建模侧先修</p>
     */
    private static boolean isStorable(String text) {
        return StringUtils.isNotEmpty(text) && text.length() <= SysBizViewRefEntity.MAX_VALUE_LENGTH;
    }
}
