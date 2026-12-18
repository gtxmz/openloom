package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 工作流引用信号扫描器：从流程定义里收集「哪个节点以哪种方式引用了哪个模型字段」
 * <p>供「模型/字段被哪些视图引用」查询把覆盖面从视图扩到工作流：删字段前能查出哪个流程的哪个节点在用它。</p>
 *
 * <p><b>为什么按节点类型类型化遍历，而不像 {@link com.openloom.core.domain.bizDesign.RefSignalScanner} 那样按键名泛化遍历：</b>
 * 流程定义的字段引用藏在四种互不相同的结构里——顶层字符串（{@code modelFieldId}）、字符串数组（{@code formFields}）、
 * 规则对象（{@code fieldPerm.rules[].fieldKey}）、条件组的 {@code valueType} 分支（只有 {@code FIELD} 才是字段引用，
 * {@code CONST} 是用户填的字面量）。泛化键名遍历会漏掉数组与规则对象，也无法区分 CONST/FIELD，
 * 把「金额 &gt; 1000」里的 1000 当成字段名。</p>
 *
 * <p><b>为什么每条信号都带来源与节点名，而不是只给一组字段名：</b>
 * 同一个字段名可能同时出现在 A 节点的表单和 B 节点的权限规则里，两者的后果完全不同——表单少一列是看得见的，
 * 权限规则失效是静默的。只给一组名字，查询侧就只能报一条含糊的「流程里出现过这个字段名」，
 * 管理员无从判断改动的影响面，也无从定位到具体节点。</p>
 *
 * <p><b>节点能力交给实现类</b>：本类只做遍历，哪个节点收哪些信号由 {@link NodeRefsProvider} 提供
 * （服务层的节点处理器实现该接口，注册表即提供者表）。新增一种承载字段引用的节点无需改动本类。</p>
 *
 * <p><b>扫描结果落反向表</b>：扫描本身只发生在工作流保存/发布/编辑版本时（{@code BizWorkflowRefService.rebuild}），
 * 结果落 {@code sys_biz_workflow_ref}（含全部历史版本快照）；引用查询按信号反查索引，
 * 与版本数无关，不实时解析任何 JSON。</p>
 *
 * <p><b>刻意不扫的三处：</b></p>
 * <ul>
 * <li>{@code Manual.pcView}/{@code mobileView} 指向的是视图而非模型字段，视图自身的引用已由反向表覆盖，
 * 顺着它再追一层只会把同一份引用报两遍；</li>
 * <li>{@code FlowEdge.rejectCondition} 按定义仅设计器展示用，引擎正向推进忽略，不构成真实引用；</li>
 * <li>子流程映射中属于子流程侧的字段（{@code inputMapping} 的键、{@code outputMapping} 的值）：
 * 与本业务的字段增删无因果关系，收进来只会让跨业务的同名字段误报。</li>
 * </ul>
 */
@Slf4j
public class FlowRefScanner {
    private FlowRefScanner() {
    }

    /**
     * 引用来源：决定命中后报哪种引用方式，也决定结论的可信度（自上而下由高到低）
     */
    public enum RefSource {
        /** 人工节点的审批人字段（{@code Manual.modelFieldId}），存的是模型字段主键，精确可直接采信 */
        FIELD_ID,
        /** 字段权限规则的目标字段与规则生效条件里引用的字段（{@code fieldPerm.rules[]}），也可能是子模型 code */
        PERM_KEY,
        /** 发起节点/人工节点的表单字段（{@code formFields}） */
        FORM_FIELD,
        /** 子流程节点的参数映射中属于本流程侧的字段（{@code inputMapping} 的值与 {@code outputMapping} 的键） */
        MAPPING,
        /** 条件分支的原始表达式文本（{@code Branch.expression}），靠词边界匹配，可信度最低 */
        EXPRESSION
    }

    /**
     * 一条引用信号
     *
     * @param source 引用来源
     * @param value  信号值（字段主键/字段名/子模型 code；{@code EXPRESSION} 时是整条表达式原文）
     * @param node   首次出现该信号的节点名
     */
    public record RefHit(RefSource source, String value, String node) {
    }

    /**
     * 流程定义中扫描出的全部引用信号（不可变）
     * <p>没有「模型ID」这一类来源：工作流绑定的是业务而非数据模型，{@code Manual} 上只有 {@code modelFieldId}，
     * 定义 JSON 里不存在承载模型ID的位置。表级引用靠 FIELD_ID 反查本表字段主键、其余来源按字段名匹配来推断。</p>
     *
     * @param hits 信号清单，按节点在定义中的出现顺序排列
     */
    public record FlowRefSignals(List<RefHit> hits) {
        public static FlowRefSignals empty() {
            return new FlowRefSignals(List.of());
        }

        public boolean isEmpty() {
            return hits.isEmpty();
        }

        /**
         * 指定来源下的信号值（去重保序）
         */
        public Set<String> values(RefSource source) {
            var values = new LinkedHashSet<String>();
            for (var hit : hits) {
                if (hit.source() == source) {
                    values.add(hit.value());
                }
            }
            return Collections.unmodifiableSet(values);
        }

        /**
         * 指定来源下引用了指定值的节点名（去重保序）
         * <p>同一字段可能在多个节点被引用，引用明细要把节点全部列出，只报第一个会让管理员漏改</p>
         */
        public List<String> nodes(RefSource source, String value) {
            var nodes = new LinkedHashSet<String>();
            for (var hit : hits) {
                if (hit.source() == source && hit.value().equals(value)) {
                    nodes.add(hit.node());
                }
            }
            return List.copyOf(nodes);
        }
    }

    /**
     * 扫描流程定义 JSON
     *
     * @param definitionJson 流程定义（{@code sys_biz_workflow.definition}），可为 null 或非法 JSON
     * @param providers      节点类型 → 引用提供者（注册表），未知类型跳过
     * @return 引用信号；定义为空、非法或无节点时返回空信号，不抛异常
     */
    public static FlowRefSignals scan(@Nullable String definitionJson,
                                      @Nullable Map<String, ? extends NodeRefsProvider> providers) {
        if (StringUtils.isEmpty(definitionJson)) {
            return FlowRefSignals.empty();
        }
        FlowDefinition definition;
        try {
            definition = JsonUtils.deserialize(definitionJson, FlowDefinition.class);
        } catch (RuntimeException e) {
            //定义由发布流程写入，正常不会非法；真遇到脏数据时引用查询漏报一个流程，好过整个查询失败。
            //必须留日志：静默漏报会让管理员误判字段无人使用
            log.warn("流程定义解析失败，本次引用查询跳过该流程: {}", e.getMessage());
            return FlowRefSignals.empty();
        }
        return scan(definition, providers);
    }

    /**
     * 扫描已反序列化的流程定义
     *
     * @param definition 流程定义，可为 null
     * @param providers  节点类型 → 引用提供者（注册表），未知类型跳过
     * @return 引用信号
     */
    public static FlowRefSignals scan(@Nullable FlowDefinition definition,
                                      @Nullable Map<String, ? extends NodeRefsProvider> providers) {
        if (definition == null || definition.getNodes() == null || providers == null || providers.isEmpty()) {
            return FlowRefSignals.empty();
        }
        var hits = new ArrayList<RefHit>();
        for (var node : definition.getNodes()) {
            if (node == null || StringUtils.isEmpty(node.getType())) {
                continue;
            }
            var provider = providers.get(node.getType());
            if (provider == null) {
                continue;
            }
            var nodeHits = provider.refs(node);
            if (nodeHits != null) {
                hits.addAll(nodeHits);
            }
        }
        return new FlowRefSignals(Collections.unmodifiableList(hits));
    }

    /**
     * 节点名（未命名时回落节点ID，两者都空则给占位文案，避免引用明细里出现空白）
     *
     * @param node 节点定义
     * @return 展示位置
     */
    public static String nodeLocation(FlowNode node) {
        if (StringUtils.isNotEmpty(node.getName())) {
            return node.getName();
        }
        return StringUtils.isNotEmpty(node.getId()) ? node.getId() : "未命名节点";
    }

    /**
     * 条件表达式是否引用了指定字段名（词边界匹配，避免 amount 命中 amountTotal）
     * <p>字段名是数据库列名，只含 ASCII 标识符字符，故 {@code \b} 的边界语义可用；
     * 这是文本匹配而非语法解析，形如 {@code "amount"} 出现在字符串字面量里也会被算作引用——
     * 该结论本就归入最低可信度的「流程条件表达式（文本匹配）」，交人工复核</p>
     *
     * @param expression 条件表达式，可为 null
     * @param fieldKey   目标字段名
     * @return 是否命中
     */
    public static boolean expressionReferences(@Nullable String expression, String fieldKey) {
        if (StringUtils.isEmpty(expression) || StringUtils.isEmpty(fieldKey)) {
            return false;
        }
        return Pattern.compile("\\b" + Pattern.quote(fieldKey) + "\\b")
                .matcher(stripFlowVariableAccess(expression)).find();
    }

    /**
     * 流程变量访问模式（operator.grade / initiator.id / instance.state 等命名空间属性）
     */
    private static final Pattern FLOW_VARIABLE_ACCESS = Pattern.compile(
            "\\b(?:" + FlowConditionVars.OPERATOR + "|" + FlowConditionVars.INITIATOR + "|" + FlowConditionVars.INSTANCE
                    + ")\\s*\\.\\s*[A-Za-z_$][A-Za-z0-9_$]*");

    /**
     * 剥离条件表达式中的流程变量访问文本（命名空间属性），避免其中的属性名（如 grade）与业务字段同名时
     * 被「模型字段被哪些流程引用」误报。条件求值匹配与反向表 token 化共用本方法，保证两侧口径一致
     *
     * @param expression 条件表达式（可为 null）
     * @return 剥离后的表达式；入参为空时原样返回
     */
    public static String stripFlowVariableAccess(@Nullable String expression) {
        if (StringUtils.isEmpty(expression)) {
            return expression;
        }
        return FLOW_VARIABLE_ACCESS.matcher(expression).replaceAll(" ");
    }
}
