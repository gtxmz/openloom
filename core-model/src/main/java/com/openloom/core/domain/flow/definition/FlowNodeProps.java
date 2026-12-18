package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import lombok.Data;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 工作流节点属性的类型化容器（对齐前端 WorkflowEditor/types.ts 的各 Properties 接口，
 * 通过 {@link #convert(Map, Class)} 从节点的原始属性键值反序列化）
 */
public final class FlowNodeProps {
    private FlowNodeProps() {
    }

    /**
     * 将节点原始属性键值转换为指定类型（空属性返回null）
     *
     * @param properties 节点原始属性（可为null）
     * @param clazz      目标类型
     * @param <T>        目标类型泛型
     * @return 转换结果；属性为空时返回null
     */
    @Nullable
    public static <T> T convert(Map<String, Object> properties, Class<T> clazz) {
        if (properties == null || properties.isEmpty()) {
            return null;
        }
        return JsonUtils.deserialize(JsonUtils.serialize(properties), clazz);
    }

    /**
     * 开始节点属性（发起人范围、发起表单字段与发起表单视图；发起人字段权限参与发起与退回重提交校验）
     */
    @Data
    public static class Start {
        /** 发起人范围（角色/部门ID，空表示所有人） */
        private List<String> initiatorScope;
        /** 发起表单字段 */
        private List<String> formFields;
        /** 发起人字段权限配置（为null表示未启用，保持历史「发起人全部字段可编辑」行为） */
        private FieldPerm fieldPerm;
        /** PC端视图（旧数据可能为视图ID字符串，读取时需兼容；承载新增/流程编辑表单界面） */
        private Object pcView;
        /** 移动端视图（旧数据可能为视图ID字符串，读取时需兼容；为空时移动端回落PC视图） */
        private Object mobileView;
        /** 删除策略：always任何情况可删/draftOnly退回后不可删（缺省）/never任何情况都不可以删 */
        private String deletePolicy;
        /** 删除待办时是否同步删除业务数据（null/true=同步删除（现状），false=保留业务行并发布取消事件由业务侧处置） */
        private Boolean deleteDataOnCancel;
    }

    /**
     * 人工节点属性（审批人/审批方式/完成条件/驳回策略/权限/表单/视图/超时）
     */
    @Data
    public static class Manual {
        /** 审批人来源：level上级/model模型字段/custom自定义 */
        private String assigneeType;
        /** 审批人用户ID列表（历史字段，兼容旧数据） */
        private List<String> assignees;
        /** 自定义审批人配置（assigneeType=custom） */
        private CustomAssignees customAssignees;
        /** 模型字段ID（assigneeType=model，存的是模型字段主键） */
        private String modelFieldId;
        /** 未匹配到审批人时的操作：skip跳过/error报错（为null按error处理） */
        private String emptyAssigneeAction;
        /** 审批方式：or或签/and会签 */
        private String approvalMode;
        /** 完成条件（缺省：或签1人、会签全部） */
        private CompletionCondition completionCondition;
        /** 驳回策略（多选）：prev上一节点/initiator发起人/specified指定节点（目标由驳回线决定）；null或空按prev处理 */
        private List<String> rejectStrategies;
        /** 操作权限：reject/transfer/cc/save/addSign/void */
        private List<String> permissions;
        /** 是否允许退回（历史字段，等同 permissions 含 reject） */
        private Boolean allowReject;
        /** 本节点可编辑的表单字段（列名/字段key；历史字段，请使用 fieldPerm） */
        private List<String> formFields;
        /** 字段权限配置（为null表示节点未启用字段权限，保持历史「全放开」行为） */
        private FieldPerm fieldPerm;
        /** PC端视图（旧数据可能为视图ID字符串，读取时需兼容） */
        private Object pcView;
        /** 移动端视图（旧数据可能为视图ID字符串，读取时需兼容） */
        private Object mobileView;
        /** 超时配置 */
        private Timeout timeout;
        /** 允许指定多人（仅 assigneeType=prev 生效；false/null 时提交弹窗单选，多传时截断首个） */
        private Boolean allowMultiple;
        /** 指定人员范围（仅 assigneeType=prev 生效；null或全空表示不限制） */
        private PrevAssigneeScope prevAssigneeScope;
        /** 是否向选人用户展示人员范围明细（仅 assigneeType=prev 且配置了范围时生效：true=列出具体角色/岗位/部门，
         * false/null=仅提示存在人员范围不列明细，未配置范围时不展示。只控制说明文字，范围过滤照旧强制生效） */
        private Boolean prevScopeTip;
        /** 逐级审批开关（仅 assigneeType=level 生效；开启后未达目标等级的审批人审批完自动转其上级） */
        private Boolean levelAscend;
        /** 逐级审批目标等级（levelAscend=true 时生效；审批人等级≥该值即审批后结束，null/≤0 视为未配置） */
        private Integer levelAscendThreshold;
    }

    /**
     * 自定义审批人配置（按类型分组存储业务键：组织类存编码、人员存账号，
     * 与具体环境的本地主键解耦，运行时按当前环境解析为ID）
     */
    @Data
    public static class CustomAssignees {
        /** 角色编码列表 */
        private List<String> roleCodes;
        /** 岗位编码列表 */
        private List<String> postCodes;
        /** 部门编码列表 */
        private List<String> deptCodes;
        /** 人员账号列表（忽略大小写） */
        private List<String> accounts;
    }

    /**
     * 「由上一节点指定人员」的人员范围配置：同时配置多个维度时须同时满足（取交集），
     * 维度内多选为任一命中即可，未配置的维度不约束；岗位/部门范围包含下级
     */
    @Data
    public static class PrevAssigneeScope {
        /** 角色编码列表（命中所配置角色之一即可） */
        private List<String> roleCodes;
        /** 岗位编码列表（含下级岗位，命中所配置岗位之一即可） */
        private List<String> postCodes;
        /** 部门编码列表（含下级部门，命中所配置部门之一即可） */
        private List<String> deptCodes;

        /**
         * 三组编码是否至少配置一组
         *
         * @return true=至少一组非空；false=全空（不限制人员范围）
         */
        public boolean hasAny() {
            return ListUtils.isNotEmpty(roleCodes) || ListUtils.isNotEmpty(postCodes) || ListUtils.isNotEmpty(deptCodes);
        }
    }

    /**
     * 完成条件（count指定人数/percent指定百分比）
     */
    @Data
    public static class CompletionCondition {
        /** 条件类型：count或percent */
        private String type;
        /** 人数或百分比数值（如50表示50%） */
        private Integer value;
    }

    /**
     * 超时配置（小时数 + 超时动作）
     */
    @Data
    public static class Timeout {
        /** 超时小时数 */
        private Double hours;
        /** 超时动作：auto_pass自动通过/auto_reject自动退回/notify仅提醒 */
        private String action;
    }

    /**
     * 人工节点字段权限配置。
     * <p>归约顺序：base = mode（缺省 READONLY）→ 按 rules 数组顺序遍历 fieldKey 匹配的规则，
     * 静态规则（when 为空）直接覆盖 base，动态规则求值命中后覆盖 base，即后配置的规则胜出。
     * 角色约束写在规则的 when 条件组里（{@link ConditionGroup#getRoleItems()}），与字段条件
     * 任意 AND/OR 嵌套，不再有独立的角色覆盖区。</p>
     */
    @Data
    public static class FieldPerm {
        /** 基础模式：READONLY全部只读（缺省）/EDITABLE全部可编辑 */
        private String mode;
        /** 字段规则列表（数组顺序即优先级，后者覆盖前者；条件可含字段条件与角色条件） */
        private List<FieldRule> rules;
    }

    /**
     * 字段权限规则（对基础模式的字段级覆盖）
     */
    @Data
    public static class FieldRule {
        /** 目标字段：主表字段用 fieldKey，子表整表用子模型 code，子表列用 {@code 子模型code$列fieldKey} */
        private String fieldKey;
        /** 命中后的权限：REQUIRED必填（隐含可写）/EDITABLE可编辑/READONLY只读/HIDDEN隐藏（非法值按只读降级） */
        private String perm;
        /** 生效条件：为空表示静态规则恒生效，非空表示条件命中才生效 */
        private ConditionGroup when;
        /** 行权限（仅 fieldKey=子表整表时有效；未配置项按本规则 perm 推导：可写→允许，只读/隐藏→禁止） */
        private RowPerm rowPerm;
    }

    /**
     * 明细表行权限（仅子表整表规则有效；null 表示未配置，按该规则 perm 推导）
     */
    @Data
    public static class RowPerm {
        /** 新增行（复制行同属新增语义） */
        private Boolean create;
        /** 编辑已有行 */
        private Boolean update;
        /** 删除行 */
        private Boolean delete;
    }

    /**
     * 条件组（AND/OR 嵌套）。items、roleItems 与 groups 分列承载，避免叶子与子组的多态反序列化。
     * <p>空组（三个列表均为空）运行期判为不命中；嵌套深度超过
     * {@link com.openloom.core.domain.flow.FieldPermEvaluator#MAX_GROUP_DEPTH} 的部分同样判为不命中。</p>
     */
    @Data
    public static class ConditionGroup {
        /** 组内逻辑：AND（缺省）/OR */
        private String logic;
        /** 字段叶子条件列表 */
        private List<ConditionItem> items;
        /** 角色叶子条件列表 */
        private List<RoleConditionItem> roleItems;
        /** 嵌套子组列表 */
        private List<ConditionGroup> groups;
    }

    /**
     * 叶子条件（字段 + 算子 + 值）。
     * <p>算子沿用 {@link com.openloom.core.domain.bizData.BizDataFilterOp} 的词汇
     * （eq/ne/like/gt/ge/lt/le/in/notIn/between/isNull/isNotNull），另支持 notLike；
     * 求值器不识别的算子判为不命中。</p>
     * <p>空值语义：被引用字段的值为空时，除 isNull/isNotNull 外一律判为不命中（含 ne），
     * 需要匹配空值请显式使用 isNull。</p>
     */
    @Data
    public static class ConditionItem {
        /** 参与判断的字段（主表 fieldKey 或子模型 code） */
        private String fieldKey;
        /** 算子 */
        private String operator;
        /** 值来源：CONST常量（缺省）/FIELD与另一字段比较 */
        private String valueType;
        /** CONST：单值 / 集合（in、notIn）/ 两元素集合（between）；FIELD：目标字段的 fieldKey */
        private Object value;
    }

    /**
     * 角色叶子条件（当前用户角色集合 + 算子 + 目标角色集合）。
     * <p>算子：in包含任一/notIn不包含任一/includesAll包含全部；空 roleCodes 恒判不命中，
     * 用户无角色时 notIn 命中、其余不命中；求值器不识别的算子判为不命中。</p>
     */
    @Data
    public static class RoleConditionItem {
        /** 算子：in包含任一/notIn不包含任一/includesAll包含全部 */
        private String operator;
        /** 目标角色编码列表 */
        private List<String> roleCodes;
    }

    /**
     * 视图引用（编码+版本号；旧数据节点属性可能直接存视图ID字符串，需调用方兼容）
     */
    @Data
    public static class ViewRef {
        /** 视图编码 */
        private String code;
        /** 版本号（空表示最新版本） */
        private Integer version;
    }

    /**
     * 条件路由节点属性（按优先级顺序评估，全不中走默认边）
     */
    @Data
    public static class Condition {
        /** 条件分支列表 */
        private List<Branch> conditions;
        /** 默认分支边ID（全不中时走该边，可不设） */
        private String defaultEdgeId;
    }

    /**
     * 条件分支项（每项关联一条出边）
     */
    @Data
    public static class Branch {
        /** 条件唯一ID */
        private String id;
        /** 条件标签（展示用） */
        private String label;
        /** 条件表达式（引擎对业务数据求值） */
        private String expression;
        /** 满足条件时走的出边ID */
        private String edgeId;
    }

    /**
     * 聚合路由节点属性（策略 + 入边过滤）
     */
    @Data
    public static class Merge {
        /** 汇聚策略：all全部/any任意/count指定条数 */
        private String strategy;
        /** 需完成的分支数（strategy=count） */
        private Integer count;
        /** 入边过滤：all全部入边/activated仅已激活入边 */
        private String edgeFilter;
    }

    /**
     * 抄送节点属性（物化抄送人并通知后自动前进）
     */
    @Data
    public static class Cc {
        /** 抄送人配置（角色/岗位/部门/人员四类并集展开为实际接收人，复用人工节点自定义审批人结构） */
        private CustomAssignees customRecipients;
        /** 抄送人用户ID列表（历史字段，已废弃不再读取，保留声明避免旧定义反序列化告警） */
        private List<String> recipients;
        /** 通知方式：site站内信/email邮件/sms短信（无通道时降级站内信） */
        private List<String> notifyMethod;
    }

    /**
     * 子流程节点属性（子流程数据独立，父子仅在触发/退回/完成三时点经映射交互；
     * 映射寻址键：主表列=裸 fieldKey，子表列=子模型code$fieldKey，子表整表=子模型code$*）
     */
    @Data
    public static class Subprocess {
        /** 引用的工作流定义ID */
        private String definitionId;
        /** 执行方式：sync同步（父令牌停靠等待子完成，缺省）/async异步（触发即走） */
        private String mode;
        /** 子实例发起人：parentInitiator父发起人（缺省）/prevOperator父当前节点执行人/fixed固定人员 */
        private String initiatorType;
        /** 固定发起人账号（initiatorType=fixed） */
        private String initiatorAccount;
        /** 输入参数映射（子流程字段→父流程字段取值） */
        private Map<String, String> inputMapping;
        /** 输出参数映射（子流程结束后回写：父流程字段→子流程字段取值） */
        private Map<String, String> outputMapping;

        /**
         * 解析映射寻址键（子表列=子模型code$fieldKey、子表整表=子模型code$*；无分隔符视为主表列）
         *
         * @param address 寻址键（可为null）
         * @return 解析结果；address为空返回null
         */
        @Nullable
        public static MappingAddress parseAddress(@Nullable String address) {
            if (address == null || address.isEmpty()) {
                return null;
            }
            int idx = address.indexOf(BizDesignFieldConstants.REF_ATTR_SEPARATOR);
            if (idx < 0) {
                return new MappingAddress(null, address);
            }
            return new MappingAddress(address.substring(0, idx),
                    address.substring(idx + BizDesignFieldConstants.REF_ATTR_SEPARATOR.length()));
        }
    }

    /**
     * 映射寻址键的解析结果
     *
     * @param subModelCode 子模型code；null表示主表列
     * @param fieldKey     字段key；子表整表时为 {@link BizDesignFieldConstants#MAPPING_WHOLE_TABLE_MARK}
     */
    public record MappingAddress(@Nullable String subModelCode, String fieldKey) {
        /**
         * 是否子表列
         *
         * @return true=子表列（寻址键含子模型code前缀）
         */
        public boolean isSubColumn() {
            return subModelCode != null;
        }

        /**
         * 是否子表整表（列位为整表标记）
         *
         * @return true=子表整表寻址
         */
        public boolean isWholeTable() {
            return subModelCode != null && BizDesignFieldConstants.MAPPING_WHOLE_TABLE_MARK.equals(fieldKey);
        }
    }

    /**
     * 任务节点属性（勾选的业务脚本，触发事件=taskNode 且启用，顺序执行）
     */
    @Data
    public static class Task {
        /** 勾选的业务脚本ID列表（可多选；定义JSON中为字符串ID） */
        private List<String> scriptIds;
    }

    /**
     * 等待事件节点属性（令牌停靠直至外部触发同名事件）
     */
    @Data
    public static class WaitEvent {
        /** 等待的事件名称（不可为空） */
        private String eventName;
    }

}
