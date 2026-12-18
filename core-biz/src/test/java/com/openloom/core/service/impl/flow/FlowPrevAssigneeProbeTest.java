package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.dept.SysDeptDTO;
import com.openloom.core.domain.flow.FlowPrevAssigneeDTO;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.flow.FlowAssigneeResolver;

/**
 * 「由上一节点指定人员」（assigneeType=prev）探测与完成条件判定的行为钉子。
 *
 * <p>钉住三块边界：</p>
 * <ol>
 * <li><b>judgeCompletion</b>——提交前探测与办结时点共用的放行判定公式，会签未完成/加签在途不得提前弹窗；</li>
 * <li><b>resolvePreset</b>——预置人员一次性消费：单选节点多传截断首个（与前端弹窗单选双保险）；</li>
 * <li><b>probeAdvance</b>——模拟令牌推进的收集/停止边界：prev 人工节点收集后停、其余人工节点停、
 * 条件按数据选边、并行全分支、范围配置原样下发（全空不下发）；等待事件/子流程/聚合/结束/作废等不可预测处一律停止
 * （宁愿不弹也不弹错；运行时到达无预置按节点空匹配策略处理）。</li>
 * </ol>
 *
 * <p>无容器测试：项目无 Mockito，{@link UnsafeAllocator} 绕过 BaseService 构造器的容器数据源获取
 * （先例 UserServiceChangePostsTest）；judgeCompletion 为包内静态方法直接调用，
 * resolvePreset/probeAdvance 为私有方法走反射，流程定义经 JSON 反序列化构建（先例 FlowDefinitionStructureTest）。</p>
 */
class FlowPrevAssigneeProbeTest {

    @Test
    void judgeCompletionFollowsApprovalModeAndCondition() {
        //缺省：或签1人即过、会签全员（探测以 approved+1 调用，即「本次操作办结后是否放行」）
        var or = manual("or", null);
        assertTrue(FlowStaticSupport.judgeCompletion(or, 3, 1), "或签1人通过即放行");
        assertFalse(FlowStaticSupport.judgeCompletion(or, 3, 0));
        var and = manual("and", null);
        assertFalse(FlowStaticSupport.judgeCompletion(and, 3, 2), "会签需全员");
        assertTrue(FlowStaticSupport.judgeCompletion(and, 3, 3));
        assertTrue(FlowStaticSupport.judgeCompletion(null, 2, 1), "props缺失按或签默认");
        assertTrue(FlowStaticSupport.judgeCompletion(manual(null, null), 2, 1), "approvalMode缺失按或签默认");
        //count：已通过数≥配置值（覆盖或签默认）
        assertFalse(FlowStaticSupport.judgeCompletion(manual("or", cond("count", 2)), 5, 1));
        assertTrue(FlowStaticSupport.judgeCompletion(manual("or", cond("count", 2)), 5, 2));
        assertTrue(FlowStaticSupport.judgeCompletion(manual("and", cond("count", 3)), 5, 3));
        //percent：整数除法比例达到即放行；total=0 不成立
        assertFalse(FlowStaticSupport.judgeCompletion(manual("and", cond("percent", 50)), 4, 1), "25%未达50%");
        assertTrue(FlowStaticSupport.judgeCompletion(manual("and", cond("percent", 50)), 4, 2), "50%达线");
        assertFalse(FlowStaticSupport.judgeCompletion(manual("or", cond("percent", 50)), 0, 0), "total=0比例条件不成立");
    }

    @Test
    void resolvePresetTruncatesUnlessAllowMultiple() throws Exception {
        var resolver = UnsafeAllocator.allocate(FlowAssigneeResolver.class);
        var method = FlowAssigneeResolver.class.getDeclaredMethod("resolvePreset", FlowNodeProps.Manual.class, List.class);
        method.setAccessible(true);
        var single = new FlowNodeProps.Manual(); //allowMultiple 缺省 null=单选
        assertEquals(List.of(), method.invoke(resolver, single, null), "无预置返回空（运行时按节点空匹配策略处理）");
        assertEquals(List.of(), method.invoke(resolver, single, List.of()));
        assertEquals(List.of(11L), method.invoke(resolver, single, List.of(11L, 22L, 33L)), "单选节点多传截断首个");
        var multi = new FlowNodeProps.Manual();
        multi.setAllowMultiple(true);
        assertEquals(List.of(11L, 22L, 33L), method.invoke(resolver, multi, List.of(11L, 22L, 33L)), "开关开启全量保留");
    }

    @Test
    void probeCollectsPrevBehindConditionEdge() throws Exception {
        //start→cc→condition：命中分支到达 prev 人工节点收集；未命中分支到达非 prev 人工节点停止
        var def = """
                {"nodes":[
                  {"id":"n1","type":"start","name":"发起"},
                  {"id":"nc","type":"cc","name":"抄送"},
                  {"id":"n3","type":"condition","name":"金额路由","properties":{"conditions":[
                    {"id":"c1","label":"大额","expression":"amount > 1000","edgeId":"e1"},
                    {"id":"c2","label":"小额","expression":"amount <= 1000","edgeId":"e2"}
                  ],"defaultEdgeId":"e2"}},
                  {"id":"nBig","type":"manual","name":"大额审批","properties":{"assigneeType":"prev","allowMultiple":true,
                    "prevAssigneeScope":{"roleCodes":["101"],"deptCodes":["201"]}}},
                  {"id":"nSmall","type":"manual","name":"小额审批","properties":{"assigneeType":"custom"}}
                ],"edges":[
                  {"id":"e0","sourceNodeId":"n1","targetNodeId":"nc"},
                  {"id":"ece","sourceNodeId":"nc","targetNodeId":"n3"},
                  {"id":"e1","sourceNodeId":"n3","targetNodeId":"nBig"},
                  {"id":"e2","sourceNodeId":"n3","targetNodeId":"nSmall"}
                ]}""";
        var big = probe(def, "n1", Map.of("amount", 5000));
        assertEquals(1, big.size(), "仅命中分支到达 prev 节点被收集");
        assertEquals("nBig", big.getFirst().getNodeId());
        assertEquals("大额审批", big.getFirst().getNodeName());
        assertTrue(big.getFirst().getAllowMultiple());
        assertEquals(List.of("101"), big.getFirst().getScope().getRoleIds(), "范围随探测原样下发");
        assertEquals(List.of("201"), big.getFirst().getScope().getDeptIds());
        assertNull(big.getFirst().getScope().getPostIds(), "未配置的维度为null（前端不过滤该维度）");
        assertTrue(probe(def, "n1", Map.of("amount", 100)).isEmpty(),
                "未命中分支到达的人工节点非 prev：到达即停止，不再向后探测");
    }

    @Test
    void scopeDeliveredOnlyWhenConfigured() throws Exception {
        //三组全空：不下发 scope（等于不限制，弹窗不过滤、不展示提示）
        var blank = """
                {"nodes":[
                  {"id":"n1","type":"start"},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev",
                    "prevAssigneeScope":{"roleCodes":[],"postCodes":[],"deptCodes":[]}}}
                ],"edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        assertNull(probe(blank, "n1", Map.of()).getFirst().getScope());
        //未配置字段：存量流程零影响
        var missing = """
                {"nodes":[
                  {"id":"n1","type":"start"},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev"}}
                ],"edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        assertNull(probe(missing, "n1", Map.of()).getFirst().getScope(), "未配置字段不下发（存量流程零影响）");
        //嵌套范围可经 FlowNodeProps.convert 解析；hasAny 判定三组
        var props = FlowNodeProps.convert(Map.of("assigneeType", "prev", "prevAssigneeScope",
                Map.of("roleCodes", List.of("101"), "postCodes", List.of("201"))), FlowNodeProps.Manual.class);
        assertTrue(props.getPrevAssigneeScope().hasAny());
        assertEquals(List.of("101"), props.getPrevAssigneeScope().getRoleCodes(), "convert解析嵌套范围");
        assertNull(props.getPrevAssigneeScope().getDeptCodes(), "未配置维度为null");
        assertFalse(FlowNodeProps.convert(Map.of("prevAssigneeScope", Map.of()), FlowNodeProps.Manual.class)
                .getPrevAssigneeScope().hasAny(), "空对象hasAny为false");
    }

    @Test
    void probeDeliversPrevScopeTipFlag() throws Exception {
        var on = """
                {"nodes":[
                  {"id":"n1","type":"start"},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev","prevScopeTip":true}}
                ],"edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        assertTrue(probe(on, "n1", Map.of()).getFirst().getPrevScopeTip(), "开关开启：前端展示范围提示");
        var off = on.replace("\"prevScopeTip\":true", "\"prevScopeTip\":false");
        assertFalse(probe(off, "n1", Map.of()).getFirst().getPrevScopeTip(), "开关关闭：只隐藏提示，不取消范围过滤");
        var missing = """
                {"nodes":[
                  {"id":"n1","type":"start"},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev"}}
                ],"edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        assertFalse(probe(missing, "n1", Map.of()).getFirst().getPrevScopeTip(),
                "存量流程无该键：默认不提示（字段恒为非null，前端无需兼容null）");
    }

    @Test
    void probeStopsAtNonPrevManual() throws Exception {
        var def = """
                {"nodes":[
                  {"id":"n1","type":"start"},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"custom"}},
                  {"id":"n3","type":"manual","name":"总经理审批","properties":{"assigneeType":"prev"}}
                ],"edges":[
                  {"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"},
                  {"id":"e2","sourceNodeId":"n2","targetNodeId":"n3"}
                ]}""";
        assertTrue(probe(def, "n1", Map.of()).isEmpty(),
                "中间隔一个人工节点（非 prev）：其后节点不是「下一个到达的」，不探测");
    }

    @Test
    void probeParallelCollectsAllBranches() throws Exception {
        var def = """
                {"nodes":[
                  {"id":"p1","type":"parallel","name":"并行"},
                  {"id":"a1","type":"manual","name":"A部门","properties":{"assigneeType":"prev","allowMultiple":true}},
                  {"id":"b1","type":"manual","name":"B部门","properties":{"assigneeType":"prev"}}
                ],"edges":[
                  {"id":"e1","sourceNodeId":"p1","targetNodeId":"a1"},
                  {"id":"e2","sourceNodeId":"p1","targetNodeId":"b1"}
                ]}""";
        var result = probe(def, "p1", Map.of());
        assertEquals(List.of("a1", "b1"), result.stream().map(FlowPrevAssigneeDTO::getNodeId).toList(),
                "并行全分支各自探测（弹窗多组）");
        assertTrue(result.get(0).getAllowMultiple());
        assertFalse(result.get(1).getAllowMultiple(), "开关缺省=false（弹窗限选1人）");
    }

    @Test
    void probeStopsAtUnpredictableNodes() throws Exception {
        //等待事件/子流程/聚合/结束/作废：到达时机不可预测，停止探测（运行时到达无预置按节点空匹配策略处理）
        for (var type : List.of("waitEvent", "subprocess", "merge", "end", "void")) {
            var def = """
                    {"nodes":[
                      {"id":"x1","type":"%s","name":"不可预测"},
                      {"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev"}}
                    ],"edges":[{"id":"e1","sourceNodeId":"x1","targetNodeId":"n2"}]}""".formatted(type);
            assertTrue(probe(def, "x1", Map.of()).isEmpty(), type + " 下游不可预测，停止探测不收集");
        }
    }

    @Test
    void probeLoopGuardAndDegenerateInputs() throws Exception {
        var loop = """
                {"nodes":[{"id":"n1","type":"start","name":"发起"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n1"}]}""";
        assertTrue(probe(loop, "n1", Map.of()).isEmpty(), "环路定义按跳数上限停止（不栈溢出）");
        var chain = """
                {"nodes":[{"id":"n1","type":"start"}],"edges":[]}""";
        assertTrue(probe(chain, "n1", Map.of()).isEmpty(), "无出边的孤立节点不收集");
        assertTrue(probe(chain, "missing", Map.of()).isEmpty(), "节点不存在直接返回");
        assertTrue(probe(chain, null, Map.of()).isEmpty(), "nodeId为null直接返回");
    }

    /**
     * 构造人工节点属性（仅需审批方式与完成条件的最小形态）
     *
     * @param approvalMode 审批方式（or/and；null 按或签）
     * @param cond         完成条件（可为null）
     * @return 人工节点属性
     */
    private static FlowNodeProps.Manual manual(String approvalMode, FlowNodeProps.CompletionCondition cond) {
        var props = new FlowNodeProps.Manual();
        props.setApprovalMode(approvalMode);
        props.setCompletionCondition(cond);
        return props;
    }

    /**
     * 构造完成条件
     *
     * @param type  条件类型（count/percent）
     * @param value 人数或百分比
     * @return 完成条件
     */
    private static FlowNodeProps.CompletionCondition cond(String type, Integer value) {
        var condition = new FlowNodeProps.CompletionCondition();
        condition.setType(type);
        condition.setValue(value);
        return condition;
    }

    /**
     * 反射调用 probeAdvance 模拟从指定节点推进一轮探测
     *
     * @param defJson    流程定义JSON
     * @param fromNodeId 起始节点ID（模拟令牌所在位置）
     * @param row        条件求值数据行（字段平铺）
     * @return 收集到的待指定节点列表
     * @throws Exception 反射调用失败
     */
    private static List<FlowPrevAssigneeDTO> probe(String defJson, String fromNodeId,
                                                   Map<String, Object> row) throws Exception {
        var engine = UnsafeAllocator.allocate(FlowAssigneeProbeService.class);
        var resolverField = FlowAssigneeProbeService.class.getDeclaredField("orgRefResolver");
        resolverField.setAccessible(true);
        resolverField.set(engine, orgRefResolver());
        var ctxField = FlowAssigneeProbeService.class.getDeclaredField("contextService");
        ctxField.setAccessible(true);
        ctxField.set(engine, UnsafeAllocator.allocate(FlowContextSupport.class));
        var def = JsonUtils.deserialize(defJson, FlowDefinition.class);
        var result = new ArrayList<FlowPrevAssigneeDTO>();
        var method = FlowAssigneeProbeService.class.getDeclaredMethod("probeAdvance",
                FlowDefinition.class, String.class, Map.class, Map.class, boolean.class, List.class, int.class);
        method.setAccessible(true);
        method.invoke(engine, def, fromNodeId, row, null, true, result, 0);
        return result;
    }

    /**
     * 构造组织引用解析器（纯数字编码按原值转ID，便于断言；三组服务走动态代理桩）
     *
     * @return 解析器
     * @throws Exception 反射注入失败
     */
    @SuppressWarnings("unchecked")
    private static FlowOrgRefResolver orgRefResolver() throws Exception {
        var resolver = UnsafeAllocator.allocate(FlowOrgRefResolver.class);
        var perm = (IPermService) Proxy.newProxyInstance(IPermService.class.getClassLoader(),
                new Class<?>[]{IPermService.class}, (proxyObj, method, args) -> switch (method.getName()) {
                    case "getRoleIdsByCodes" -> ((List<String>) args[0]).stream().map(Long::valueOf).toList();
                    case "toString" -> "IPermServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var post = (IPostService) Proxy.newProxyInstance(IPostService.class.getClassLoader(),
                new Class<?>[]{IPostService.class}, (proxyObj, method, args) -> switch (method.getName()) {
                    case "getListByCodes" -> ((List<String>) args[0]).stream().map(code -> {
                        var entity = new SysPostEntity();
                        entity.setId(Long.valueOf(code));
                        entity.setCode(code);
                        return entity;
                    }).toList();
                    case "toString" -> "IPostServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var dept = (IDeptService) Proxy.newProxyInstance(IDeptService.class.getClassLoader(),
                new Class<?>[]{IDeptService.class}, (proxyObj, method, args) -> switch (method.getName()) {
                    case "getListByCodes" -> ((List<String>) args[0]).stream().map(code -> {
                        var dto = new SysDeptDTO();
                        dto.setId(Long.valueOf(code));
                        dto.setCode(code);
                        return dto;
                    }).toList();
                    case "toString" -> "IDeptServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        inject(resolver, "permService", perm);
        inject(resolver, "postService", post);
        inject(resolver, "deptService", dept);
        return resolver;
    }

    /**
     * 反射注入字段
     *
     * @param target 目标对象
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 反射失败
     */
    private static void inject(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
