package com.openloom.dataflow.engine.node;

import java.util.ArrayList;
import java.util.List;

/**
 * 节点属性表单项：随 {@code /dataflow/nodeTypes} 下发，前端属性面板按 type 渲染控件（前后端同源，避免前端 v-if 链膨胀）。
 *
 * @param name         配置键（写入节点 properties 的键名）
 * @param label        显示标签
 * @param type         控件类型：string/number/boolean/select/textarea/sql/json/expr/condition/mapping/column-list/var-list/kv-list/json-template/field-mapping/typed-value/setvar-assignments/multiline/ds-ref/table/record-list/db-column-mapping/assignee-list/channel-select/subflow/java-script/richtext
 * @param required     是否必填
 * @param options      候选值（select 使用）
 * @param defaultValue 默认值
 * @param placeholder  占位提示
 * @param help         帮助说明（展示为 tooltip）
 * @param note         字段下方的补充说明（直接展示在控件下方，适合需要常驻可见的提示）
 * @param visibleWhen  显示条件：{@code 属性名 == 字面量} 或 {@code 属性名 != 字面量}，多条件用 {@code &&} 连接；
 *                     字面量可为 '文本'、true/false 或数字；为空表示始终显示
 * @param columnSource 列来源端口：{@code input:N} 表示候选列取自第 N 个输入端口的上游输出列（N 从 0 起）；
 *                     {@code table:<顶层属性名>} 表示候选列取自该顶层字段所选表的元数据列（仅前端消费）；
 *                     为空表示不按上游推导（自由输入或由字段自身逻辑提供候选）
 * @param rules        校验规则（前后端同源执行；空表示除 required 外无额外约束）
 * @param itemFields   行内子字段（仅 record-list / db-column-mapping 使用）：name 即行对象键名，声明顺序即展示与写回顺序；
 *                     子字段 visibleWhen 以行对象为求值上下文；子字段 required 只驱动前端星号与行内提示，
 *                     不参与规则执行器（行级必填用 itemsRequired / itemOneOf 规则表达）
 * @since 0.0.1
 */
public record PropertyField(String name, String label, String type, boolean required,
                            List<PropertyOption> options, Object defaultValue, String placeholder, String help,
                            String note, String visibleWhen, String columnSource, List<FieldRule> rules,
                            List<PropertyField> itemFields) {

    /**
     * 归一规则与子字段清单（规则 null 视为空；子字段空视为 null，配合全局 NON_NULL 避免协议噪音）
     */
    public PropertyField {
        rules = rules == null ? List.of() : List.copyOf(rules);
        itemFields = itemFields == null || itemFields.isEmpty() ? null : List.copyOf(itemFields);
    }

    /**
     * 构造属性字段（不含子字段，历史 12 参签名兼容）
     *
     * @param name         配置键
     * @param label        显示标签
     * @param type         控件类型
     * @param required     是否必填
     * @param options      候选值
     * @param defaultValue 默认值
     * @param placeholder  占位提示
     * @param help         帮助说明
     * @param note         补充说明
     * @param visibleWhen  显示条件
     * @param columnSource 列来源端口
     * @param rules        校验规则
     */
    public PropertyField(String name, String label, String type, boolean required,
                         List<PropertyOption> options, Object defaultValue, String placeholder, String help,
                         String note, String visibleWhen, String columnSource, List<FieldRule> rules) {
        this(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, rules, null);
    }

    /**
     * 构造属性字段（不含列来源，历史签名兼容）
     *
     * @param name         配置键
     * @param label        显示标签
     * @param type         控件类型
     * @param required     是否必填
     * @param options      候选值
     * @param defaultValue 默认值
     * @param placeholder  占位提示
     * @param help         帮助说明
     * @param note         补充说明
     * @param visibleWhen  显示条件
     */
    public PropertyField(String name, String label, String type, boolean required,
                         List<PropertyOption> options, Object defaultValue, String placeholder, String help,
                         String note, String visibleWhen) {
        this(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen, null,
                List.of());
    }

    /**
     * 构造属性字段（不含补充说明与显示条件，历史签名兼容）
     *
     * @param name         配置键
     * @param label        显示标签
     * @param type         控件类型
     * @param required     是否必填
     * @param options      候选值
     * @param defaultValue 默认值
     * @param placeholder  占位提示
     * @param help         帮助说明
     */
    public PropertyField(String name, String label, String type, boolean required,
                         List<PropertyOption> options, Object defaultValue, String placeholder, String help) {
        this(name, label, type, required, options, defaultValue, placeholder, help, null, null, null, List.of());
    }

    /**
     * 字符串输入
     *
     * @param name  配置键
     * @param label 标签
     * @return 字段
     */
    public static PropertyField string(String name, String label) {
        return new PropertyField(name, label, "string", true, List.of(), null, null, null);
    }

    /**
     * 布尔开关
     *
     * @param name         配置键
     * @param label        标签
     * @param defaultValue 默认值
     * @return 字段
     */
    public static PropertyField bool(String name, String label, boolean defaultValue) {
        return new PropertyField(name, label, "boolean", false, List.of(), defaultValue, null, null);
    }

    /**
     * 数值输入
     *
     * @param name         配置键
     * @param label        标签
     * @param defaultValue 默认值，可空
     * @return 字段
     */
    public static PropertyField number(String name, String label, Number defaultValue) {
        return new PropertyField(name, label, "number", false, List.of(), defaultValue, null, null);
    }

    /**
     * 下拉选择
     *
     * @param name    配置键
     * @param label   标签
     * @param options 候选值
     * @return 字段
     */
    public static PropertyField select(String name, String label, List<PropertyOption> options) {
        return new PropertyField(name, label, "select", true, options, null, null, null);
    }

    /**
     * 下拉选择（带默认值）
     *
     * @param name         配置键
     * @param label        标签
     * @param options      候选值
     * @param defaultValue 默认值
     * @return 字段
     */
    public static PropertyField select(String name, String label, List<PropertyOption> options, String defaultValue) {
        return new PropertyField(name, label, "select", true, options, defaultValue, null, null);
    }

    /**
     * 追加补充说明（常驻展示在控件下方）
     *
     * @param note 说明文本
     * @return 新字段
     */
    public PropertyField withNote(String note) {
        return new PropertyField(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, rules, itemFields);
    }

    /**
     * 追加显示条件（属性条件不满足时前端隐藏该字段）
     *
     * @param visibleWhen 条件表达式
     * @return 新字段
     */
    public PropertyField withVisibleWhen(String visibleWhen) {
        return new PropertyField(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, rules, itemFields);
    }

    /**
     * 追加列候选来源声明（前端按声明提供候选，逗号分隔多来源取首个非空）
     *
     * @param columnSource 列来源，如 {@code input:0}、{@code table:<顶层属性名>}、{@code mapping:<映射属性名>}
     * @return 新字段
     */
    public PropertyField withColumnSource(String columnSource) {
        return new PropertyField(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, rules, itemFields);
    }

    /**
     * 追加校验规则
     *
     * @param rule 规则
     * @return 新字段
     */
    public PropertyField withRule(FieldRule rule) {
        return withRules(List.of(rule));
    }

    /**
     * 追加多条校验规则
     *
     * @param extra 规则清单
     * @return 新字段
     */
    public PropertyField withRules(List<FieldRule> extra) {
        List<FieldRule> merged = new ArrayList<>(rules);
        merged.addAll(extra);
        return new PropertyField(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, merged, itemFields);
    }

    /**
     * 追加行内子字段（record-list / db-column-mapping 使用）
     *
     * @param itemFields 子字段清单
     * @return 新字段
     */
    public PropertyField withItemFields(List<PropertyField> itemFields) {
        return new PropertyField(name, label, type, required, options, defaultValue, placeholder, help, note, visibleWhen,
                columnSource, rules, itemFields);
    }

    /**
     * 行编辑字段（record-list）
     *
     * @param name       配置键
     * @param label      显示标签
     * @param help       帮助说明
     * @param itemFields 行内子字段
     * @return 字段
     */
    public static PropertyField recordList(String name, String label, String help, List<PropertyField> itemFields) {
        return new PropertyField(name, label, "record-list", false, List.of(), null, null, help, null, null, null,
                List.of(), itemFields);
    }

    /**
     * 候选值
     *
     * @param value 取值
     * @param label 显示文本
     * @since 0.0.1
     */
    public record PropertyOption(String value, String label) {
    }
}
