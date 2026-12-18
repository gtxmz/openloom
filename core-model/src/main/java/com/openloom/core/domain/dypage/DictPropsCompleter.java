package com.openloom.core.domain.dypage;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 页面 schema 的字典来源补全器：把「绑定了带字典 CODE 字段」的选项组件的数据来源统一改为字段字典。
 *
 * <p>口径：前端在设计态绑定带字典的 CODE 字段后会把「数据来源」锁定为字段字典，但存量页面里仍可能是
 * 静态数据/接口/旧字典快照，且模型事后更换字段字典时页面配置不会自动跟随。后端在 schema 出口处按
 * 组件根层的 {@code modelFieldId} 实时回填 {@code props.optionsDataSource="dict"} 与
 * {@code props.dictId=字段当前字典}，使运行时以字段字典为准，无需重新发布页面。</p>
 *
 * <p>只作用于返回给前端的字符串副本，调用方严禁把结果写回实体/缓存（否则设计器 getById 与分享声明集
 * 都会被这份推导结果污染）。组件类型白名单见 {@link DictSourceComponents}——普通组件上的同名
 * {@code modelFieldId} 不参与补全，避免把无关配置改写成字典来源。</p>
 *
 * <p>本类为纯静态工具（无状态、不读库），字典查询由调用方以 {@code dictLookup} 注入，
 * 便于无容器单测。</p>
 */
public final class DictPropsCompleter {
    /**
     * 组件子节点数组键：与前端 designer schema 的扁平化口径一致
     * （children / labelChildren / headerChildren / headerRightChildren / footerChildren）
     */
    private static final String[] CHILD_KEYS = {"children", "labelChildren", "headerChildren", "headerRightChildren", "footerChildren"};

    /**
     * 数据来源取值：数据字典
     */
    private static final String SOURCE_DICT = "dict";

    /**
     * 组件根层承载模型字段ID的键名
     */
    private static final String MODEL_FIELD_ID_KEY = "modelFieldId";

    /**
     * 组件根层的子组件容器键名
     */
    private static final String COMPONENTS_KEY = "components";

    private DictPropsCompleter() {
    }

    /**
     * 按 {@code modelFieldId} 把选项组件的数据来源补全为字段字典。
     *
     * <p>短路口径（命中任一即原样返回原字符串，不做任何序列化往返，保证未受影响的页面字节不变）：
     * schema 为空、不含 {@code "modelFieldId"}、解析失败或根不是对象、没有可补全的字段绑定、
     * 字典查询结果为空、补全后无任何改动。</p>
     *
     * @param schema     页面 schema 原文（可能为 null 或空串）
     * @param dictLookup 字段ID列表到「字段ID字符串 -&gt; 字典ID字符串」的查询函数，
     *                   入参为去重升序的字段ID列表（与 {@code BizModelMetaService#getFieldDictIds} 的缓存键口径一致）
     * @return 补全后的 schema 文本；无需补全时返回入参原字符串
     */
    public static String complete(String schema, Function<List<Long>, Map<String, String>> dictLookup) {
        if (StringUtils.isEmpty(schema) || dictLookup == null || !schema.contains("\"" + MODEL_FIELD_ID_KEY + "\"")) {
            return schema;
        }
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(schema);
        } catch (Exception e) {
            //解析失败的 schema 无法补全，交由渲染端按原配置处理
            return schema;
        }
        if (!(parsed instanceof Map<?, ?> root)) {
            return schema;
        }
        var fieldIds = new LinkedHashSet<Long>();
        collectFieldIds(root.get(COMPONENTS_KEY), fieldIds);
        if (fieldIds.isEmpty()) {
            return schema;
        }
        var dictByField = dictLookup.apply(fieldIds.stream().sorted().toList());
        if (dictByField == null || dictByField.isEmpty()) {
            return schema;
        }
        if (fillDictProps(root.get(COMPONENTS_KEY), dictByField) == 0) {
            return schema;
        }
        return JsonUtils.serialize(parsed);
    }

    /**
     * 递归收集「选项组件且已绑定模型字段」的字段ID。
     *
     * @param components 组件列表节点（非列表结构时忽略）
     * @param target     字段ID累加集合（去重，插入顺序为首次出现顺序）
     */
    private static void collectFieldIds(Object components, Set<Long> target) {
        if (!(components instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> comp)) {
                continue;
            }
            if (comp.get("type") instanceof String type && DictSourceComponents.isDictSource(type)
                    && comp.get("props") instanceof Map<?, ?>) {
                var fieldId = parseId(comp.get(MODEL_FIELD_ID_KEY));
                if (fieldId != null) {
                    target.add(fieldId);
                }
            }
            for (String key : CHILD_KEYS) {
                collectFieldIds(comp.get(key), target);
            }
        }
    }

    /**
     * 递归写回字典来源：命中「选项组件 + 已绑定且字段有字典」时覆盖 {@code props.optionsDataSource} 与
     * {@code props.dictId}；组件的 props 缺失或不是对象时跳过，不为其新建 props。
     *
     * <p>字典ID统一写成字符串：雪花ID超出 JS 安全整数范围，写成 JSON 数字会在前端解析时丢精度。</p>
     *
     * @param components  组件列表节点（非列表结构时忽略）
     * @param dictByField 字段ID字符串到字典ID字符串的映射
     * @return 实际发生改动的组件数量（0 表示 schema 无需变化）
     */
    private static int fillDictProps(Object components, Map<String, String> dictByField) {
        if (!(components instanceof List<?> list)) {
            return 0;
        }
        int changed = 0;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> comp)) {
                continue;
            }
            if (comp.get("type") instanceof String type && DictSourceComponents.isDictSource(type)
                    && comp.get("props") instanceof Map<?, ?> rawProps) {
                var fieldId = parseId(comp.get(MODEL_FIELD_ID_KEY));
                var dictId = fieldId == null ? null : dictByField.get(String.valueOf(fieldId));
                if (dictId != null) {
                    @SuppressWarnings("unchecked")
                    var props = (Map<String, Object>) rawProps;
                    if (!SOURCE_DICT.equals(props.get("optionsDataSource")) || !dictId.equals(props.get("dictId"))) {
                        props.put("optionsDataSource", SOURCE_DICT);
                        props.put("dictId", dictId);
                        changed++;
                    }
                }
            }
            for (String key : CHILD_KEYS) {
                changed += fillDictProps(comp.get(key), dictByField);
            }
        }
        return changed;
    }

    /**
     * 把组件上的 {@code modelFieldId} 解析为字段ID：JSON 数字与纯数字字符串都接受，
     * 其余形态（null、布尔、非数字字符串、小数）一律视为未绑定。
     *
     * @param value JSON 原始值
     * @return 字段ID；不可解析时为 null
     */
    private static Long parseId(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            var trimmed = text.trim();
            if (StringUtils.isEmpty(trimmed)) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
