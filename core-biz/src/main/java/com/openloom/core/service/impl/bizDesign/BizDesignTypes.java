package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * {@code BizDesignService} 拆分后的内部数据载体（原内部类/record 原样迁出）。
 */
class BizDesignTypes {

    /**
         * 导入字段行的校验后规格（模型尚未落库，先收集校验再统一写入）
         *
         * @param name        字段名称
         * @param fieldKey    数据库字段名（小写）
         * @param type        业务字段类型
         * @param length      长度/精度（平台加密列已折算为明文口径），无长度概念为 null
         * @param scale       小数位数（仅 DECIMAL），其余为 null
         * @param required    是否必填
         * @param description 描述（取列注释），可为 null
         * @param sort        排序号（取物理列序）
         * @param builtIn     是否内置字段
         * @param encryptType 平台加密列的加密方式（NONE/AES/TOKEN 名称），非平台加密列为 null
         */
    record ImportFieldSpec(String name, String fieldKey, String type, Integer length, Integer scale,
                                   boolean required, @Nullable String description, int sort, boolean builtIn,
                                   @Nullable String encryptType) {
    }

    /**
         * 一次引用查询的目标
         * <p>三个比对集合全部实时算而不进反向表：这样模型字段的新增/删除/改名不会让反向表变脏，
         * 反向表只需要在视图保存时重建</p>
         *
         * @param model         被查模型
         * @param targetField   被查字段；为 null 表示查整张表
         * @param ownedKeys     本表全部字段名
         * @param ownedFieldIds 本表全部字段ID（字符串形式，与工作流信号同口径）
         * @param fieldKeyById  本表字段ID → 字段名，供引用明细把ID翻译成人能看懂的字段名
         * @param refFieldIds   以本表为数据来源的 OBJECT 字段ID（这些字段出现在视图/流程里即间接引用本表）
         * @param refFieldKeys  上述 OBJECT 字段的字段名
         * @param compositeKeys 子表模型的「子模型code$字段名/整表标记」合成键（子流程映射中的寻址键形态；非子表模型为空集）
         */
    record RefTarget(SysBizDataModelEntity model, @Nullable SysBizDataModelFieldEntity targetField,
                             Set<String> ownedKeys, Set<String> ownedFieldIds, Map<String, String> fieldKeyById,
                             Set<String> refFieldIds, Set<String> refFieldKeys, Set<String> compositeKeys) {
    }

    /**
         * 待判定的视图及其分版本信号（新旧两种信号来源共用判定逻辑，差异只在信号怎么来）
         * <p>信号按版本分组：主表当前内容一组（版本号=view.version），历史版本快照各一组。
         * 逐版本判定后聚合「命中了哪些版本」，引用查询才能显示版本。</p>
         */
    record ViewSignals(SysBizViewEntity view, Map<Integer, RefSignalScanner.RefSignals> signalsByVersion) {
    }

    /**
         * 引用判定结果
         */
    record RefDecision(String refType, String refDetail) {
    }

    /**
         * 表达式来源的命中结果
         *
         * @param keys  被表达式引用的字段名
         * @param nodes 命中的表达式所在节点名
         */
    record ExpressionHits(List<String> keys, List<String> nodes) {
    }

    /**
         * 子表类组件的绑定信号
         *
         * @param componentLabel 组件标签（报错定位用，缺失时回落组件类型）
         * @param bindingId      modelFieldId 绑定值（字段ID或子模型ID）
         */
    record SubTableBinding(String componentLabel, String bindingId) {
    }

    /**
         * 业务视图字段名绑定信号
         *
         * @param componentLabel 组件标签（报错定位用；缺失时回落组件类型）
         * @param field          控件字段名
         * @param modelFieldId   绑定的模型字段ID，或子表整表绑定的子模型ID；未绑定为 null
         */
    record FieldNameBinding(String componentLabel, String field, Long modelFieldId) {
    }

    /**
         * 映射校验的业务模型上下文（硬校验与警告清单共用）
         *
         * @param mainFieldTypes 主表列（fieldKey→字段类型）
         * @param subFieldTypes  子表列（子模型code→(fieldKey→字段类型)）
         * @param subRelations   子表与主表关联关系（子模型code→ONE_TO_ONE/ONE_TO_MANY）
         */
    record MappingModelCtx(Map<String, String> mainFieldTypes,
                                   Map<String, Map<String, String>> subFieldTypes,
                                   Map<String, String> subRelations) {
    }

    /**
         * 字段权限规则条目
         *
         * @param label 规则展示标签（第N条规则）
         * @param rule  字段规则
         */
    record RuleEntry(String label, FlowNodeProps.FieldRule rule) {
    }

    /**
         * 工作流定义中引用的组织业务键集合（角色/岗位/部门编码、人员账号）
         *
         * @param roleCodes 角色编码集合
         * @param postCodes 岗位编码集合
         * @param deptCodes 部门编码集合
         * @param accounts  人员账号集合
         */
    record OrgRefs(Set<String> roleCodes, Set<String> postCodes, Set<String> deptCodes, Set<String> accounts) {
    }
}
