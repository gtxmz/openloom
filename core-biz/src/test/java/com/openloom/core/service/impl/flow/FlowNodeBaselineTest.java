package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.SysFlowRecordEntity;
import com.openloom.core.domain.flow.SysFlowTokenEntity;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * parallel/merge/cc/task/subprocess/waitEvent 六种节点的回归基线。
 *
 * <p>现有工作流测试只覆盖 start/manual/condition/void/end，这六种节点零测试，是节点 SPI 改造的最大
 * 回归盲区。本类以「可观察的落库副作用」为断言对象（插入的令牌/节点记录/办理记录、令牌状态翻转、
 * 被消耗令牌的行ID），经反射驱动真实 {@code advance} 链路；同一套断言在 SPI 迁移前后都必须保持绿。</p>
 *
 * <p>项目无 Mockito：{@link UnsafeAllocator} 绕过引擎构造器，数据源桩按实体分叉并捕获写入批次，
 * 查询桩对令牌表返回预设停靠令牌；推进目标统一设为等待事件节点，使递归在停靠点终止。</p>
 */
class FlowNodeBaselineTest {

    /**
     * 并行节点按出边克隆令牌：原令牌消耗、每条边一个新令牌，且各分支在等待事件处停靠
     */
    @Test
    void parallelClonesTokenPerEdgeAndStopsAtWaitEvent() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                node("p", FlowConst.TYPE_PARALLEL, "并行", null),
                waitNode("w1", "分支一"),
                waitNode("w2", "分支二")),
                List.of(edge("e1", "p", "w1"), edge("e2", "p", "w2")));
        var token = token(9001L, "p");
        captured.tokens.add(token);

        advance(service, flowCtx(instance(), def), token);

        var clones = captured.of(SysFlowTokenEntity.class);
        assertEquals(2, clones.size(), "每条出边克隆一个令牌");
        assertEquals(List.of("w1", "w2"), clones.stream().map(SysFlowTokenEntity::getNodeId).toList());
        assertTrue(clones.stream().allMatch(t -> FlowConst.TOKEN_WAITING_EVENT.equals(t.getState())),
                "分支令牌在等待事件节点停靠");
        assertTrue(clones.stream().allMatch(t -> t.getActivatedEdges() != null
                        && t.getActivatedEdges().contains(FlowConst.FORK_MARK_PREFIX + 9001L)),
                "克隆令牌应携带本次分叉组标记：" + clones.stream().map(SysFlowTokenEntity::getActivatedEdges).toList());
        assertEquals(1, nodeInstances(captured, "p").size(), "并行节点只留一条执行记录");
        assertEquals(FlowConst.NODE_COMPLETED, nodeInstances(captured, "p").getFirst().getState());
        assertEquals(2, captured.of(SysFlowNodeInstanceEntity.class).stream()
                .filter(n -> FlowConst.TYPE_WAIT_EVENT.equals(n.getNodeType())).count(), "两条分支各停靠一次");
        assertTrue(captured.touched(SysFlowTokenEntity.class, 9001L), "原令牌置为已消耗");
    }

    /**
     * 聚合节点未满足汇聚条件：令牌停靠等待，不产生下游记录
     */
    @Test
    void mergeWaitsWhenArrivedLessThanRequired() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                mergeNode("m"),
                waitNode("w", "后续")),
                List.of(edge("ea", "a", "m"), edge("eb", "b", "m"), edge("ec", "m", "w")));
        var token = token(9101L, "m");
        captured.tokens.add(token);

        advance(service, flowCtx(instance(), def), token);

        assertEquals(FlowConst.TOKEN_MERGE_WAIT, token.getState(), "仅到达一条分支时令牌停靠");
        var records = nodeInstances(captured, "m");
        assertEquals(1, records.size());
        assertEquals(FlowConst.NODE_RUNNING, records.getFirst().getState(), "停靠期间聚合节点保持进行中");
        assertTrue(nodeInstances(captured, "w").isEmpty(), "未放行不得推进下游");
    }

    /**
     * 聚合节点满足策略（all）：放行当前令牌、消耗其余停靠令牌并推进下游
     */
    @Test
    void mergeReleasesAndConsumesOtherTokensWhenAllArrived() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                mergeNode("m"),
                waitNode("w", "后续")),
                List.of(edge("ea", "a", "m"), edge("eb", "b", "m"), edge("ec", "m", "w")));
        var current = token(9201L, "m");
        var other = token(9202L, "m");
        other.setState(FlowConst.TOKEN_MERGE_WAIT);
        captured.tokens.add(current);
        captured.tokens.add(other);

        advance(service, flowCtx(instance(), def), current);

        // 放行后当前令牌继续推进到下游等待事件并被改写为停靠态；放行写入的 RUNNING 更新与其余令牌消耗都要留痕
        assertTrue(captured.touched(SysFlowTokenEntity.class, 9201L), "放行令牌状态更新落库");
        assertTrue(captured.touched(SysFlowTokenEntity.class, 9202L), "其余停靠令牌被消耗");
        assertEquals(FlowConst.NODE_COMPLETED, nodeInstances(captured, "m").getFirst().getState());
        assertEquals(1, nodeInstances(captured, "w").size(), "放行后推进到下游等待事件");
    }

    /**
     * 同一并行分叉组的兄弟分支已放行本节点后，迟到令牌必须直接消耗，不再二次推进下游
     */
    @Test
    void mergeConsumesLateSiblingWhenSiblingAlreadyReleased() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                mergeNode("m"),
                waitNode("w", "后续")),
                List.of(edge("ea", "a", "m"), edge("eb", "b", "m"), edge("ec", "m", "w")));
        var late = token(9302L, "m");
        late.setActivatedEdges("[\"#fork:9000\",\"eb\"]");
        captured.tokens.add(late);

        var releasedBy = token(9301L, "m");
        releasedBy.setActivatedEdges("[\"#fork:9000\",\"ea\"]");
        releasedBy.setState(FlowConst.TOKEN_CONSUMED);
        captured.tokens.add(releasedBy);
        var releasedInstance = new SysFlowNodeInstanceEntity();
        releasedInstance.setId(7001L);
        releasedInstance.setInstanceId(8001L);
        releasedInstance.setNodeId("m");
        releasedInstance.setState(FlowConst.NODE_COMPLETED);
        releasedInstance.setTokenId(9301L);
        captured.completedInstances.add(releasedInstance);

        advance(service, flowCtx(instance(), def), late);

        assertTrue(captured.touched(SysFlowTokenEntity.class, 9302L), "迟到兄弟令牌应被消耗");
        assertTrue(nodeInstances(captured, "m").stream()
                .noneMatch(n -> FlowConst.NODE_COMPLETED.equals(n.getState())), "迟到令牌不得再写完成记录");
        assertTrue(nodeInstances(captured, "w").isEmpty(), "迟到令牌不得推进下游");
    }

    /**
     * 环回后新一轮令牌携带新分叉标记，与上一轮完成记录不共享分叉组，必须按正常聚合处理
     */
    @Test
    void mergeTreatsNewForkGroupAsNewRound() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                mergeNode("m"),
                waitNode("w", "后续")),
                List.of(edge("ea", "a", "m"), edge("eb", "b", "m"), edge("ec", "m", "w")));
        var current = token(9402L, "m");
        current.setActivatedEdges("[\"#fork:9100\",\"ea\"]");

        var previousRound = token(9401L, "m");
        previousRound.setActivatedEdges("[\"#fork:9000\",\"ea\"]");
        previousRound.setState(FlowConst.TOKEN_CONSUMED);
        captured.tokens.add(previousRound);
        var previousInstance = new SysFlowNodeInstanceEntity();
        previousInstance.setId(7002L);
        previousInstance.setInstanceId(8001L);
        previousInstance.setNodeId("m");
        previousInstance.setState(FlowConst.NODE_COMPLETED);
        previousInstance.setTokenId(9401L);
        captured.completedInstances.add(previousInstance);

        advance(service, flowCtx(instance(), def), current);

        assertEquals(FlowConst.TOKEN_MERGE_WAIT, current.getState(), "新分叉组应按正常聚合停靠等待");
        assertTrue(nodeInstances(captured, "w").isEmpty(), "未达到汇聚条件不得推进下游");
    }

    /**
     * 抄送节点未配置接收人：留痕后自动前进，不依赖接收人解析
     */
    @Test
    void ccWithoutRecipientsRecordsSkipAndAdvances() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                node("c", FlowConst.TYPE_CC, "抄送", null),
                waitNode("w", "后续")),
                List.of(edge("e1", "c", "w")));
        var token = token(9301L, "c");

        advance(service, flowCtx(instance(), def), token);

        assertEquals(FlowConst.NODE_COMPLETED, nodeInstances(captured, "c").getFirst().getState());
        var records = captured.of(SysFlowRecordEntity.class);
        assertEquals(1, records.size(), "跳过也要留办理记录");
        assertTrue(records.getFirst().getComment().contains("未配置接收人"), records.getFirst().getComment());
        assertEquals(1, nodeInstances(captured, "w").size(), "抄送节点自动前进");
    }

    /**
     * 任务节点未勾选脚本：跳过并前进，不触碰业务数据与脚本执行器
     */
    @Test
    void taskWithoutScriptsSkipsAndAdvances() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var def = define(List.of(
                node("t", FlowConst.TYPE_TASK, "任务", null),
                waitNode("w", "后续")),
                List.of(edge("e1", "t", "w")));
        var token = token(9401L, "t");

        advance(service, flowCtx(instance(), def), token);

        assertEquals(FlowConst.NODE_SKIPPED, nodeInstances(captured, "t").getFirst().getState());
        assertEquals(1, nodeInstances(captured, "w").size());
    }

    /**
     * 等待事件节点：未配置事件名拒绝进入；配置后令牌停靠并写入事件名
     */
    @Test
    void waitEventRequiresNameAndParksToken() throws Exception {
        var captured = new Captured();
        var service = fixture(captured);
        var missing = define(List.of(node("w", FlowConst.TYPE_WAIT_EVENT, "等待", null)),
                List.of(edge("e1", "w", "w")));
        var error = assertThrows(ArgumentException.class,
                () -> advance(service, flowCtx(instance(), missing), token(9501L, "w")));
        assertTrue(error.getMessage().contains("未配置事件名称"), error.getMessage());

        var configured = define(List.of(node("w", FlowConst.TYPE_WAIT_EVENT, "等待",
                Map.of("eventName", "支付回调"))), List.of(edge("e1", "w", "w")));
        var token = token(9502L, "w");
        advance(service, flowCtx(instance(), configured), token);
        assertEquals(FlowConst.TOKEN_WAITING_EVENT, token.getState());
        assertEquals("支付回调", token.getWaitingEvent());
        assertEquals(FlowConst.NODE_RUNNING, nodeInstances(captured, "w").getFirst().getState());
    }

    /**
     * 子流程节点：缺定义、定义ID非法、工作流不存在三种配置缺陷均不创建子实例。
     * <p>测试定义未包含开始节点，触发失败后的回退链路自身失败；按「回退失败必须上抛、整笔推进回滚」的
     * 语义（避免父令牌永久停靠），此处应抛出 ArgumentException 而不是静默吞掉。</p>
     */
    @Test
    void subprocessConfigurationDefectsFallBackWithoutCreatingChild() throws Exception {
        var missing = define(List.of(node("s", FlowConst.TYPE_SUBPROCESS, "子流程", null)),
                List.of(edge("e1", "s", "s")));
        assertSubprocessFailure(missing, 9601L, "未配置工作流");

        var malformed = define(List.of(node("s", FlowConst.TYPE_SUBPROCESS, "子流程",
                Map.of("definitionId", "abc"))), List.of(edge("e1", "s", "s")));
        assertSubprocessFailure(malformed, 9602L, "格式不合法");

        var absent = define(List.of(node("s", FlowConst.TYPE_SUBPROCESS, "子流程",
                Map.of("definitionId", "123"))), List.of(edge("e1", "s", "s")));
        assertSubprocessFailure(absent, 9603L, "子流程工作流不存在");
    }

    /**
     * 驱动一次子流程推进并断言失败回滚：回退链路失败时异常上抛、留失败记录、未创建子实例
     *
     * @param def        流程定义
     * @param tokenId    令牌ID
     * @param expected   失败原因关键字
     */
    private static void assertSubprocessFailure(FlowDefinition def, Long tokenId, String expected) {
        var captured = new Captured();
        var service = fixture(captured);
        var token = token(tokenId, "s");
        var error = assertThrows(ArgumentException.class,
                () -> advance(service, flowCtx(instance(), def), token));
        assertTrue(error.getMessage().contains("开始节点"), "回退链路失败应上抛缺少开始节点：" + error.getMessage());
        var failures = captured.of(SysFlowRecordEntity.class).stream()
                .filter(r -> FlowConst.ACTION_SUBPROCESS_FAIL.equals(r.getAction())).toList();
        assertEquals(1, failures.size(), "配置缺陷要留失败记录");
        assertTrue(failures.getFirst().getComment().contains(expected), failures.getFirst().getComment());
        assertTrue(captured.of(SysFlowInstanceEntity.class).isEmpty(), "失败回退不得创建子实例");
        assertTrue(captured.of(SysFlowTokenEntity.class).isEmpty(), "失败回退不得克隆令牌");
    }

    // ==================== 装配与桩 ====================

    private static FlowTokenService fixture(Captured captured) {
        var ctx = UnsafeAllocator.allocate(FlowContextSupport.class);
        setField(ctx, "db", stubDb(captured));
        setField(ctx, "bizDesignService", designService());
        var notify = UnsafeAllocator.allocate(FlowNotifyService.class);
        setField(notify, "db", stubDb(captured));
        setField(notify, "bizDesignService", designService());
        var tokens = UnsafeAllocator.allocate(FlowTokenService.class);
        setField(tokens, "db", stubDb(captured));
        setField(tokens, "contextService", ctx);
        setField(tokens, "notifyService", notify);
        return tokens;
    }

    private static IBizDesignService designService() {
        return proxy(IBizDesignService.class, (p, method, args) -> switch (method.getName()) {
            case "getWorkflowById" -> null;
            default -> defaultValue(method);
        });
    }

    private static EasyEntityQuery stubDb(Captured captured) {
        return proxy(EasyEntityQuery.class, (p, method, args) -> switch (method.getName()) {
            case "insertable" -> {
                if (args[0] instanceof List<?> list) {
                    captured.inserted.addAll(list);
                } else {
                    captured.inserted.add(args[0]);
                }
                yield chain(method.getReturnType());
            }
            case "updatable" -> updatableStub(method.getReturnType(), (Class<?>) args[0], captured);
            case "queryable" -> queryStub(method.getReturnType(), (Class<?>) args[0], captured);
            default -> defaultValue(method);
        });
    }

    /**
     * 更新桩：记录 whereById 命中的实体类型与行ID，链式方法回自身
     */
    private static Object updatableStub(Class<?> type, Class<?> entityType, Captured captured) {
        return Proxy.newProxyInstance(FlowNodeBaselineTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "whereById" -> {
                        captured.updates.add(new Touched(entityType, args[0]));
                        yield p;
                    }
                    case "where", "setColumns", "batch" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 查询桩：令牌表返回预设停靠令牌，节点实例表返回预设完成记录，其余返回空结果
     */
    private static Object queryStub(Class<?> type, Class<?> entityType, Captured captured) {
        return Proxy.newProxyInstance(FlowNodeBaselineTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "where", "select", "orderBy", "orderByDesc", "whereById" -> p;
                    case "toList" -> entityType == SysFlowTokenEntity.class ? captured.tokens
                            : entityType == SysFlowNodeInstanceEntity.class ? captured.completedInstances
                            : new ArrayList<>();
                    case "count" -> entityType == SysFlowTokenEntity.class ? (long) captured.tokens.size() : 0L;
                    case "firstOrNull", "any" -> null;
                    default -> defaultValue(method);
                });
    }

    private static Object chain(Class<?> type) {
        return Proxy.newProxyInstance(FlowNodeBaselineTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "where", "whereById", "batch", "setColumns" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    // ==================== 反射驱动 ====================

    /**
     * 构造引擎内部运行上下文（私有 record，按规范构造器反射创建）
     */
    private static Object flowCtx(SysFlowInstanceEntity instance, FlowDefinition def) throws Exception {
        var type = Class.forName(FlowTypes.class.getName() + "$FlowCtx");
        var ctor = type.getDeclaredConstructor(SysFlowInstanceEntity.class, FlowDefinition.class, Map.class);
        ctor.setAccessible(true);
        return ctor.newInstance(instance, def, Map.of());
    }

    /**
     * 反射调用私有推进入口 advance(FlowCtx, token, prevActor)
     */
    private static void advance(FlowTokenService service, Object flowCtx, SysFlowTokenEntity token) throws Exception {
        var method = FlowTokenService.class.getDeclaredMethod("advance", flowCtx.getClass(),
                SysFlowTokenEntity.class, Long.class);
        method.setAccessible(true);
        try {
            method.invoke(service, flowCtx, token, null);
        } catch (InvocationTargetException e) {
            // 剥离反射包装，业务异常按真实类型向用例传播
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    // ==================== 定义构造 ====================

    private static SysFlowInstanceEntity instance() {
        var instance = new SysFlowInstanceEntity();
        instance.setId(8001L);
        instance.setInitiatorId(1001L);
        instance.setModelId(4001L);
        instance.setDataId(6001L);
        instance.setState(FlowConst.STATE_RUNNING);
        instance.setTitle("基线流程");
        return instance;
    }

    private static SysFlowTokenEntity token(Long id, String nodeId) {
        var token = new SysFlowTokenEntity();
        token.setId(id);
        token.setInstanceId(8001L);
        token.setNodeId(nodeId);
        token.setState(FlowConst.TOKEN_RUNNING);
        return token;
    }

    private static FlowDefinition define(List<FlowNode> nodes, List<FlowEdge> edges) {
        var def = new FlowDefinition();
        def.setNodes(new ArrayList<>(nodes));
        def.setEdges(new ArrayList<>(edges));
        return def;
    }

    private static FlowNode node(String id, String type, String name, Map<String, Object> props) {
        var node = new FlowNode();
        node.setId(id);
        node.setType(type);
        node.setName(name);
        node.setProperties(props);
        return node;
    }

    private static FlowNode waitNode(String id, String name) {
        return node(id, FlowConst.TYPE_WAIT_EVENT, name, Map.of("eventName", "事件-" + id));
    }

    private static FlowNode mergeNode(String id) {
        return node(id, FlowConst.TYPE_MERGE, "聚合", Map.of("strategy", "all"));
    }

    private static FlowEdge edge(String id, String from, String to) {
        var edge = new FlowEdge();
        edge.setId(id);
        edge.setSourceNodeId(from);
        edge.setTargetNodeId(to);
        return edge;
    }

    // ==================== 断言辅助 ====================

    private static List<SysFlowNodeInstanceEntity> nodeInstances(Captured captured, String nodeId) {
        return captured.of(SysFlowNodeInstanceEntity.class).stream()
                .filter(n -> nodeId.equals(n.getNodeId())).toList();
    }

    // ==================== 通用反射/代理辅助 ====================

    private static void setField(Object target, String name, Object value) {
        for (var clazz = target.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            try {
                var field = clazz.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("无法注入字段：" + name, e);
            }
        }
        throw new IllegalStateException("字段不存在：" + name);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(FlowNodeBaselineTest.class.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    private static Object defaultValue(Method method) {
        var returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }

    /**
     * 桩捕获容器：插入实体、whereById 命中记录、令牌表预设
     */
    private static final class Captured {
        /** insertable 捕获的实体（含批量展开） */
        final List<Object> inserted = new ArrayList<>();
        /** updatable.whereById 命中的实体类型与行ID */
        final List<Touched> updates = new ArrayList<>();
        /** 令牌表查询预设（聚合判定与当前节点刷新使用） */
        final List<SysFlowTokenEntity> tokens = new ArrayList<>();
        /** 节点实例表查询预设（聚合节点识别同轮已放行使用） */
        final List<SysFlowNodeInstanceEntity> completedInstances = new ArrayList<>();

        @SuppressWarnings("unchecked")
        <T> List<T> of(Class<T> type) {
            return inserted.stream().filter(type::isInstance).map(o -> (T) o).toList();
        }

        boolean touched(Class<?> type, Object id) {
            return updates.stream().anyMatch(u -> u.entityType() == type
                    && (id == null ? u.id() == null : id.equals(u.id())));
        }
    }

    /**
     * 行级更新命中记录
     */
    private record Touched(Class<?> entityType, Object id) {
    }
}
