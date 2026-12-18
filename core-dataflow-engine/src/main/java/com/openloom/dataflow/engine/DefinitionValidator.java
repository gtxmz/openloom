package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.dataflow.engine.node.builtin.ConditionBranchNode;
import com.openloom.dataflow.engine.node.builtin.DfApiOutNode;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 数据处理流定义校验器：通用结构校验（复用引擎执行计划校验）+ 宿主场景规则。
 * <p>场景规则：API 场景必须恰好一个「接口输出」节点且为末端节点；TASK 场景禁止出现「接口输出」节点。</p>
 *
 * @since 0.0.1
 */
@Component
@XSlf4j
public class DefinitionValidator {
    /**
     * 节点属性中的数据源引用键
     */
    private static final String DS_REF_KEY = "dsRef";
    /**
     * 内部流程最大嵌套层数（与 SubFlowExecutor 的运行期上限一致）
     */
    private static final int SUBFLOW_MAX_DEPTH = 3;
    /**
     * 内部流程校验起始层级
     */
    private static final int SUBFLOW_START_DEPTH = 0;
    /**
     * 执行引擎（结构校验）
     */
    @Inject
    private DataFlowEngine engine;
    /**
     * 节点注册表（节点类型识别）
     */
    @Inject
    private NodeRegistry registry;

    /**
     * 一次编译结果：解析后的定义与执行计划（运行侧复用，避免准备与执行各编译一次）
     *
     * @param definition 解析后的定义
     * @param plan       执行计划
     */
    public record CompiledFlow(DfDefinition definition, DataFlowEngine.Plan plan) {
    }

    /**
     * 解析定义 JSON
     *
     * @param definition 定义 JSON
     * @return 定义
     * @throws BusinessException 解析失败时
     */
    public DfDefinition parse(String definition) {
        AssertUtils.notEmpty(definition, "数据处理流定义不能为空");
        DfDefinition def;
        try {
            def = JsonUtils.deserialize(definition, DfDefinition.class);
        } catch (Exception e) {
            throw new BusinessException("数据处理流定义解析失败", e.getMessage());
        }
        AssertUtils.notNull(def, "数据处理流定义不能为空");
        return def;
    }

    /**
     * 解析并校验定义（结构 + 场景规则）
     *
     * @param definition 定义 JSON
     * @param scene      宿主场景
     * @return 解析后的定义
     */
    public DfDefinition validate(String definition, NodeScene scene) {
        var def = parse(definition);
        validate(def, scene);
        return def;
    }

    /**
     * 校验定义（结构 + 场景规则）
     *
     * @param def   定义
     * @param scene 宿主场景
     */
    public void validate(DfDefinition def, NodeScene scene) {
        // 结构校验：节点类型/属性/入出边数/无环（节点自身 validate 一并执行）
        engine.compile(def);
        validateExtras(def, scene, null);
    }

    /**
     * 结构化校验（收集模式）：返回问题清单与不阻断提示，供 AI 生成与画布校验定位问题
     *
     * @param definition 定义 JSON
     * @param scene      宿主场景
     * @return 校验报告（解析失败时 definition 为空、问题分类为 PARSE）
     */
    public ValidationReport validateReport(String definition, NodeScene scene) {
        var collector = new ValidationReport.Collector();
        DfDefinition def;
        try {
            def = parse(definition);
        } catch (RuntimeException e) {
            collector.add(ValidationReport.CODE_PARSE, null, null, ValidationReport.describe(e));
            return new ValidationReport(null, collector.issues(), List.of());
        }
        return validateReport(def, scene);
    }

    /**
     * 结构化校验（收集模式）
     *
     * @param def   定义
     * @param scene 宿主场景
     * @return 校验报告
     */
    public ValidationReport validateReport(DfDefinition def, NodeScene scene) {
        var collector = new ValidationReport.Collector();
        engine.buildPlanCollect(def, false, collector);
        validateExtras(def, scene, collector);
        return new ValidationReport(def, collector.issues(), writeMutexWarnings(def));
    }

    /**
     * 解析、校验并编译执行计划（结构校验只做一次，计划供运行侧直接复用）
     *
     * @param definition 定义 JSON
     * @param scene      宿主场景
     * @return 定义与执行计划
     */
    public CompiledFlow validateAndCompile(String definition, NodeScene scene) {
        return validateAndCompile(parse(definition), scene);
    }

    /**
     * 校验并编译执行计划（结构校验只做一次，计划供运行侧直接复用）
     *
     * @param def   定义
     * @param scene 宿主场景
     * @return 定义与执行计划
     */
    public CompiledFlow validateAndCompile(DfDefinition def, NodeScene scene) {
        var plan = engine.compile(def);
        validateExtras(def, scene, null);
        return new CompiledFlow(def, plan);
    }

    /**
     * 结构编译之外的定义规则（预定义变量/连线条件/内部流程/宿主场景）
     *
     * @param def       定义
     * @param scene     宿主场景
     * @param collector 问题收集器（null=抛异常模式）
     */
    private void validateExtras(DfDefinition def, NodeScene scene, ValidationReport.Collector collector) {
        validatePredefinedVars(def, collector);
        validateEdgeConditions(def, collector);
        validateSubFlows(def, SUBFLOW_START_DEPTH, collector, null);
        validateScene(def, scene, collector);
    }

    /**
     * 断言失败时按模式处理：抛异常模式按原语义抛参数异常，收集模式记录问题
     *
     * @param collector 问题收集器（null=抛异常模式）
     * @param condition 断言条件
     * @param code      问题分类
     * @param nodeId    节点ID
     * @param field     属性名
     * @param message   问题说明
     */
    private void assertOrCollect(ValidationReport.Collector collector, boolean condition, String code,
                                 String nodeId, String field, String message) {
        if (condition) {
            return;
        }
        if (collector == null) {
            AssertUtils.isTrue(false, message);
        }
        collector.add(code, nodeId, field, message);
    }

    /**
     * 业务异常按模式处理：抛异常模式原样抛出，收集模式记录问题
     *
     * @param collector 问题收集器（null=抛异常模式）
     * @param code      问题分类
     * @param nodeId    节点ID
     * @param field     属性名
     * @param message   问题说明
     */
    private void failOrCollect(ValidationReport.Collector collector, String code, String nodeId, String field,
                               String message) {
        if (collector == null) {
            throw new BusinessException(message);
        }
        collector.add(code, nodeId, field, message);
    }

    /**
     * 校验条件分支的连线约束：至少一条出线、恰好一条默认线、非默认线必须有条件、默认线不得配条件
     *
     * @param def       定义
     * @param collector 问题收集器（null=抛异常模式）
     */
    private void validateEdgeConditions(DfDefinition def, ValidationReport.Collector collector) {
        if (def.getNodes() == null) {
            return;
        }
        List<DfEdgeSpec> allEdges = def.getEdges() == null ? List.of() : def.getEdges();
        for (DfNodeSpec node : def.getNodes()) {
            if (!ConditionBranchNode.TYPE.equals(node.getType())) {
                continue;
            }
            String prefix = "节点「" + (StringUtils.isEmpty(node.getName()) ? node.getId() : node.getName()) + "」";
            List<DfEdgeSpec> outEdges = allEdges.stream()
                    .filter(edge -> node.getId() != null && node.getId().equals(edge.getSource()))
                    .toList();
            if (outEdges.isEmpty()) {
                assertOrCollect(collector, false, ValidationReport.CODE_EDGE_CONDITION, node.getId(), null,
                        prefix + "条件分支至少需要连接一条出线");
                continue;
            }
            int defaults = 0;
            for (DfEdgeSpec edge : outEdges) {
                Map<String, Object> properties = edge.getProperties() == null ? Map.of() : edge.getProperties();
                boolean isDefault = isDefaultEdge(properties);
                String condition = properties.get("condition") == null
                        ? "" : String.valueOf(properties.get("condition")).trim();
                if (isDefault) {
                    defaults++;
                    assertOrCollect(collector, condition.isEmpty(), ValidationReport.CODE_EDGE_CONDITION,
                            node.getId(), null, prefix + "默认连线不能再配置条件");
                } else {
                    assertOrCollect(collector, !condition.isEmpty(), ValidationReport.CODE_EDGE_CONDITION,
                            node.getId(), null, prefix + "非默认连线必须配置条件（或将其中一条设为默认线）");
                }
            }
            assertOrCollect(collector, defaults == 1, ValidationReport.CODE_EDGE_CONDITION, node.getId(), null,
                    prefix + "必须且只能指定一条默认连线，当前 " + defaults + " 条");
        }
    }

    /**
     * 判断连线是否为默认线（兼容布尔与字符串两种存法）
     *
     * @param properties 连线属性
     * @return 默认线返回 true
     */
    private boolean isDefaultEdge(Map<String, Object> properties) {
        Object value = properties.get("default");
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && "true".equalsIgnoreCase(String.valueOf(value).trim());
    }

    /**
     * 递归校验内部流程（循环容器等的 subflow 属性）：结构、变量、连线条件与场景规则（禁接口输出）
     *
     * @param def             定义
     * @param depth           当前层级（顶层为 0）
     * @param collector       问题收集器（null=抛异常模式）
     * @param containerNodeId 最外层容器节点ID（顶层为 null；非 null 时内部问题原样上抛，由最外层统一归并）
     */
    private void validateSubFlows(DfDefinition def, int depth, ValidationReport.Collector collector,
                                  String containerNodeId) {
        if (def.getNodes() == null) {
            return;
        }
        for (DfNodeSpec node : def.getNodes()) {
            NodeHandler handler = registry.contains(node.getType()) ? registry.get(node.getType()) : null;
            if (handler == null) {
                continue;
            }
            for (PropertyField field : handler.propertySchema()) {
                if (!"subflow".equals(field.type())) {
                    continue;
                }
                Object raw = node.getProperties() == null ? null : node.getProperties().get(field.name());
                if (raw == null) {
                    continue;
                }
                int next = depth + 1;
                if (next > SUBFLOW_MAX_DEPTH) {
                    assertOrCollect(collector, false, ValidationReport.CODE_SUBFLOW, node.getId(), field.name(),
                            "节点「" + (StringUtils.isEmpty(node.getName()) ? node.getId() : node.getName())
                                    + "」内部流程嵌套超过 " + SUBFLOW_MAX_DEPTH + " 层上限，请拆分子流程");
                    continue;
                }
                DfDefinition sub;
                try {
                    sub = parseSubFlow(node, field, raw);
                } catch (RuntimeException e) {
                    if (collector == null) {
                        throw e;
                    }
                    collector.add(ValidationReport.CODE_SUBFLOW, node.getId(), field.name(),
                            ValidationReport.describe(e));
                    continue;
                }
                // 与运行期同源：先补「循环项」虚拟输入，再按完整图校验（子图内未接线节点自动取当前循环行）
                DfDefinition augmented = LoopSubFlowAugmenter.augment(sub, registry);
                if (collector == null) {
                    engine.validate(augmented, true);
                    validatePredefinedVars(augmented, null);
                    validateEdgeConditions(augmented, null);
                    // 内部流程不允许「接口输出」（由 TASK 场景规则覆盖），其余结构规则与主图一致
                    validateScene(augmented, NodeScene.TASK, null);
                    validateSubFlows(augmented, next, null, null);
                    continue;
                }
                var subCollector = new ValidationReport.Collector();
                String owner = containerNodeId == null ? node.getId() : containerNodeId;
                engine.buildPlanCollect(augmented, true, subCollector);
                validatePredefinedVars(augmented, subCollector);
                validateEdgeConditions(augmented, subCollector);
                validateScene(augmented, NodeScene.TASK, subCollector);
                validateSubFlows(augmented, next, subCollector, owner);
                for (ValidationReport.Issue issue : subCollector.issues()) {
                    if (containerNodeId != null) {
                        collector.add(issue.code(), issue.nodeId(), issue.field(), issue.message());
                        continue;
                    }
                    String origin = issue.nodeId() == null || issue.nodeId().isEmpty()
                            ? "" : "节点[" + issue.nodeId() + "] ";
                    collector.add(issue.code(), owner, issue.field(), "内部流程：" + origin + issue.message());
                }
            }
        }
    }

    /**
     * 解析内部流程定义（兼容对象与 JSON 文本两种配置形态）
     *
     * @param node  节点定义（错误提示用）
     * @param field 字段（错误提示用）
     * @param raw   原始配置
     * @return 内部流程定义
     */
    private DfDefinition parseSubFlow(DfNodeSpec node, PropertyField field, Object raw) {
        String prefix = "节点「" + (StringUtils.isEmpty(node.getName()) ? node.getId() : node.getName())
                + "」" + field.label();
        DfDefinition sub;
        try {
            sub = raw instanceof String text
                    ? JsonUtils.deserialize(text, DfDefinition.class)
                    : JsonUtils.deserialize(JsonUtils.serialize(raw), DfDefinition.class);
        } catch (Exception e) {
            throw new BusinessException(prefix + "解析失败", e.getMessage());
        }
        AssertUtils.notNull(sub, prefix + "为空");
        AssertUtils.isTrue(sub.getNodes() != null && !sub.getNodes().isEmpty(), prefix + "为空，请先编辑内部流程");
        return sub;
    }

    /**
     * 收集写入串行警告（不阻断保存）：多个写节点落入同一目标时只能排队执行，
     * 目标无法静态确定时按全局独占处理，均需提示配置人。
     *
     * @param def 定义
     * @return 警告文案清单（无冲突时为空）
     */
    public List<String> writeMutexWarnings(DfDefinition def) {
        if (def == null || def.getNodes() == null) {
            return List.of();
        }
        int writeCount = 0;
        var groups = new LinkedHashMap<String, List<String>>();
        var dynamicNames = new ArrayList<String>();
        for (var node : def.getNodes()) {
            var type = node.getType();
            if (StringUtils.isEmpty(type) || !registry.contains(type)) {
                continue;
            }
            NodeHandler handler = registry.get(type);
            if (!handler.write()) {
                continue;
            }
            writeCount++;
            String name = StringUtils.isEmpty(node.getName()) ? node.getId() : node.getName();
            String key = handler.writeMutexKey(node.getProperties());
            if (key == null) {
                // 写入目标尚未配置：不参与串行推导，避免未配置节点被误判为同一目标
                continue;
            }
            if (key.isBlank()) {
                dynamicNames.add(name);
            } else {
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(name);
            }
        }
        if (writeCount < 2) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            var names = entry.getValue();
            if (names.size() < 2) {
                continue;
            }
            warnings.add("节点「" + String.join("」与「", names) + "」" + describeWriteTarget(entry.getKey())
                    + "，将排队串行执行，无法并行");
        }
        for (String name : dynamicNames) {
            warnings.add("节点「" + name + "」的写入目标含动态变量，无法静态确定，将与所有写入节点串行执行");
        }
        return warnings;
    }

    /**
     * 写互斥键转可读文案
     *
     * @param key 互斥键（db|dsRef|table 或 api|scheme://host:port）
     * @return 目标描述
     */
    private String describeWriteTarget(String key) {
        String[] parts = key.split("\\|", 3);
        if (parts.length == 3 && "db".equals(parts[0])) {
            String ds = parts[1].isBlank() ? "默认数据源" : parts[1];
            return "写入同一张表（数据源「" + ds + "」、表「" + parts[2] + "」）";
        }
        if (parts.length == 2 && "api".equals(parts[0])) {
            return "调用同一主机（" + parts[1] + "）";
        }
        return "写入同一目标（" + key + "）";
    }

    /**
     * 校验预定义变量名称不重复（常量节点等声明运行前变量的节点）
     *
     * @param def       定义
     * @param collector 问题收集器（null=抛异常模式）
     */
    private void validatePredefinedVars(DfDefinition def, ValidationReport.Collector collector) {
        Map<String, String> owners = new LinkedHashMap<>();
        for (DfNodeSpec node : def.getNodes() == null ? List.<DfNodeSpec>of() : def.getNodes()) {
            NodeHandler handler = registry.contains(node.getType()) ? registry.get(node.getType()) : null;
            if (handler == null) {
                continue;
            }
            Map<String, Object> properties = node.getProperties() == null ? Map.of() : node.getProperties();
            for (String name : handler.predefinedVars(properties).keySet()) {
                String key = name == null ? "" : name.trim();
                if (key.isEmpty()) {
                    continue;
                }
                String owner = owners.putIfAbsent(key, node.getId());
                if (owner != null) {
                    failOrCollect(collector, ValidationReport.CODE_VAR, node.getId(), null,
                            "常量名称[" + key + "]重复定义");
                }
            }
        }
    }

    /**
     * 仅校验宿主场景规则（不执行结构与节点属性校验，供单元测试与轻量场景复用）
     *
     * @param def   定义
     * @param scene 宿主场景
     */
    public void validateScene(DfDefinition def, NodeScene scene) {
        validateScene(def, scene, null);
    }

    /**
     * 仅校验宿主场景规则（不执行结构与节点属性校验）
     *
     * @param def       定义
     * @param scene     宿主场景
     * @param collector 问题收集器（null=抛异常模式）
     */
    private void validateScene(DfDefinition def, NodeScene scene, ValidationReport.Collector collector) {
        var apiOutIds = apiOutNodeIds(def);
        if (scene == NodeScene.TASK) {
            assertOrCollect(collector, apiOutIds.isEmpty(), ValidationReport.CODE_SCENE,
                    apiOutIds.isEmpty() ? null : apiOutIds.getFirst(), null,
                    "定时任务的数据处理流不能包含「接口输出」节点");
            return;
        }
        assertOrCollect(collector, apiOutIds.size() == 1, ValidationReport.CODE_SCENE,
                apiOutIds.isEmpty() ? null : apiOutIds.getFirst(), null,
                apiOutIds.isEmpty()
                        ? "数据处理流缺少「接口输出」节点，无法定义接口返回内容"
                        : "数据处理流存在多个「接口输出」节点，只允许一个");
        if (apiOutIds.size() != 1) {
            return;
        }
        var apiOutId = apiOutIds.getFirst();
        var hasDownstream = def.getEdges() == null ? false : def.getEdges().stream()
                .anyMatch(edge -> apiOutId.equals(edge.getSource()));
        assertOrCollect(collector, !hasDownstream, ValidationReport.CODE_SCENE, apiOutId, null,
                "「接口输出」节点必须是末端节点，不能再连接下游");
    }

    /**
     * 取「接口输出」节点ID（无则 null）
     *
     * @param def 定义
     * @return 节点ID
     */
    public String apiOutNodeId(DfDefinition def) {
        var ids = apiOutNodeIds(def);
        return ids.isEmpty() ? null : ids.getFirst();
    }

    /**
     * 取「接口输出」节点定义（无则 null）
     *
     * @param def 定义
     * @return 节点
     */
    public DfNodeSpec apiOutNode(DfDefinition def) {
        var id = apiOutNodeId(def);
        if (id == null || def.getNodes() == null) {
            return null;
        }
        for (var node : def.getNodes()) {
            if (id.equals(node.getId())) {
                return node;
            }
        }
        return null;
    }

    /**
     * 取全部「接口输出」节点ID
     *
     * @param def 定义
     * @return 节点ID清单
     */
    public List<String> apiOutNodeIds(DfDefinition def) {
        if (def == null || def.getNodes() == null) {
            return List.of();
        }
        return def.getNodes().stream()
                .filter(node -> DfApiOutNode.TYPE.equals(node.getType()))
                .map(DfNodeSpec::getId)
                .toList();
    }

    /**
     * 查找首个写节点（匿名只读校验用）
     *
     * @param def 定义
     * @return 写节点展示名；无写节点返回 null
     */
    public String findWriteNode(DfDefinition def) {
        if (def == null || def.getNodes() == null) {
            return null;
        }
        for (var node : def.getNodes()) {
            var type = node.getType();
            if (StringUtils.isEmpty(type) || !registry.contains(type)) {
                continue;
            }
            NodeHandler handler = registry.get(type);
            if (handler.write()) {
                return StringUtils.isEmpty(node.getName()) ? node.getId() : node.getName();
            }
        }
        return null;
    }

    /**
     * 收集定义中声明的数据源引用（节点属性 dsRef 固化白名单；空清单=仅默认数据源）
     *
     * @param def 定义
     * @return 数据源名集合（空串代表默认数据源）
     */
    public Set<String> collectDatasourceRefs(DfDefinition def) {
        var refs = new LinkedHashSet<String>();
        if (def != null && def.getNodes() != null) {
            for (var node : def.getNodes()) {
                Map<String, Object> props = node.getProperties();
                if (props == null) {
                    continue;
                }
                Object dsRef = props.get(DS_REF_KEY);
                refs.add(dsRef == null ? "" : String.valueOf(dsRef).trim());
            }
        }
        if (refs.isEmpty()) {
            refs.add("");
        }
        return refs;
    }
}
