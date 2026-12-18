package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.kernel.plugin.PluginNodeUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作流节点注册表：启动期收集容器内全部 {@link FlowNodeHandler} 实现（内置 + 业务扩展），
 * 做类型唯一、内置完整与命名分段 fail-fast 校验。
 * <p>命名分段：内置节点沿用裸值（start/manual/...，保证存量流程定义无需迁移），
 * 业务扩展必须使用 {@code biz:{模块}:{节点}}；撞名、缺前缀或内置缺失直接阻断启动。</p>
 */
@Component
@Slf4j
public class FlowNodeRegistry {
    /**
     * 业务扩展节点类型前缀
     */
    public static final String BIZ_PREFIX = "biz:";
    /**
     * 内置节点类型全集（缺一即启动失败）
     */
    private static final Set<String> BUILTIN_TYPES = Set.of(FlowConst.TYPE_START, FlowConst.TYPE_END,
            FlowConst.TYPE_VOID, FlowConst.TYPE_MANUAL, FlowConst.TYPE_CONDITION, FlowConst.TYPE_PARALLEL,
            FlowConst.TYPE_MERGE, FlowConst.TYPE_CC, FlowConst.TYPE_SUBPROCESS, FlowConst.TYPE_TASK,
            FlowConst.TYPE_WAIT_EVENT, FlowConst.TYPE_ANNOTATION);
    /**
     * 开始节点类型
     */
    private static final Set<String> START_TYPES = Set.of(FlowConst.TYPE_START);
    /**
     * 表单可编辑节点类型（开始/人工）
     */
    private static final Set<String> FORM_EDITABLE_TYPES = Set.of(FlowConst.TYPE_START, FlowConst.TYPE_MANUAL);
    /**
     * 人工节点类型
     */
    private static final Set<String> MANUAL_TYPES = Set.of(FlowConst.TYPE_MANUAL);
    /**
     * 抄送节点类型
     */
    private static final Set<String> CC_TYPES = Set.of(FlowConst.TYPE_CC);
    /**
     * 条件节点类型
     */
    private static final Set<String> CONDITION_TYPES = Set.of(FlowConst.TYPE_CONDITION);
    /**
     * 子流程节点类型
     */
    private static final Set<String> SUBPROCESS_TYPES = Set.of(FlowConst.TYPE_SUBPROCESS);
    /**
     * 类型 → 处理器
     */
    private final Map<String, FlowNodeHandler> handlers = new LinkedHashMap<>();
    /**
     * 类型 → 插件归属（仅插件在运行时动态注册的节点；用于插件停用/卸载时按 owner 注销）
     */
    private final Map<String, String> owners = new LinkedHashMap<>();
    /**
     * 类型元数据清单（按分组+名称排序，供前端节点库）
     */
    private volatile List<FlowNodeTypeMeta> metas = List.of();

    /**
     * 启动期收集并校验全部节点实现
     */
    @Init
    public void init() {
        collect(org.noear.solon.Solon.context());
    }

    /**
     * 收集指定容器内的全部节点实现（启动期与测试共用）
     *
     * @param context 应用上下文
     */
    public synchronized void collect(AppContext context) {
        registerAll(context.getBeansOfType(FlowNodeHandler.class));
    }

    /**
     * 内置节点实现清单（不含容器收集的业务扩展）
     *
     * @return 内置实现清单
     */
    static List<FlowNodeHandler> builtinHandlers() {
        return List.of(new StartNodeHandler(), new EndNodeHandler(), new VoidNodeHandler(),
                new ManualNodeHandler(), new ConditionNodeHandler(), new ParallelNodeHandler(),
                new MergeNodeHandler(), new CcNodeHandler(), new SubprocessNodeHandler(), new TaskNodeHandler(),
                new WaitEventNodeHandler(), new AnnotationNodeHandler());
    }

    /**
     * 仅内置实现的注册表（不依赖容器，单测与无容器场景兜底）
     *
     * @return 内置注册表实例
     */
    public static FlowNodeRegistry builtinOnly() {
        var registry = new FlowNodeRegistry();
        registry.registerAll(builtinHandlers());
        return registry;
    }

    /**
     * 按类型取处理器
     *
     * @param type 节点类型
     * @return 处理器
     * @throws ArgumentException 类型未注册时
     */
    public FlowNodeHandler get(String type) {
        var handler = handlers.get(type);
        if (handler == null) {
            if (type != null && type.startsWith(BIZ_PREFIX)) {
                throw new PluginNodeUnavailableException(type,
                        "插件节点类型[" + type + "]的处理器未在本节点装载（插件未启用或尚未预铺完成）");
            }
            throw new ArgumentException("不支持的节点类型[" + type + "]");
        }
        return handler;
    }

    /**
     * 节点类型所属插件ID（仅插件运行时注册的节点）
     *
     * @param type 节点类型
     * @return 插件ID；内置节点或未注册返回 null
     */
    public String ownerOf(String type) {
        return type == null ? null : owners.get(type);
    }

    /**
     * 插件登记的全部节点类型（供卸载引用检查）
     *
     * @param owner 插件ID
     * @return 类型清单（未登记返回空清单）
     */
    public java.util.List<String> typesOf(String owner) {
        if (owner == null) {
            return java.util.List.of();
        }
        return owners.entrySet().stream().filter(e -> owner.equals(e.getValue()))
                .map(java.util.Map.Entry::getKey).toList();
    }

    /**
     * 类型是否已注册
     *
     * @param type 节点类型
     * @return 已注册返回 true
     */
    public boolean contains(String type) {
        return handlers.containsKey(type);
    }

    /**
     * 按类型取处理器，未注册返回 null（供「定义里可能有未知类型」的只读扫描场景）
     *
     * @param type 节点类型
     * @return 处理器或 null
     */
    public FlowNodeHandler find(String type) {
        return handlers.get(type);
    }

    /**
     * 全部处理器（类型 → 实现，只读），同时作为引用扫描的提供者表
     *
     * @return 只读处理器映射
     */
    public Map<String, FlowNodeHandler> handlers() {
        return Collections.unmodifiableMap(handlers);
    }

    /**
     * 类型是否为开始节点（供无容器静态判定复用）
     *
     * @param type 节点类型（可为 null）
     * @return true=开始节点
     */
    public static boolean isStartType(String type) {
        return type != null && START_TYPES.contains(type);
    }

    /**
     * 类型是否支持表单编辑（开始/人工节点）
     *
     * @param type 节点类型（可为 null）
     * @return true=表单可编辑节点
     */
    public static boolean isFormEditableType(String type) {
        return type != null && FORM_EDITABLE_TYPES.contains(type);
    }

    /**
     * 类型是否为人工节点（供原始 JSON 扫描等无容器场景复用）
     *
     * @param type 节点类型（可为 null）
     * @return true=人工节点
     */
    public static boolean isManualType(String type) {
        return type != null && MANUAL_TYPES.contains(type);
    }

    /**
     * 类型是否为抄送节点
     *
     * @param type 节点类型（可为 null）
     * @return true=抄送节点
     */
    public static boolean isCcType(String type) {
        return type != null && CC_TYPES.contains(type);
    }

    /**
     * 类型是否为条件节点
     *
     * @param type 节点类型（可为 null）
     * @return true=条件节点
     */
    public static boolean isConditionType(String type) {
        return type != null && CONDITION_TYPES.contains(type);
    }

    /**
     * 类型是否为子流程节点
     *
     * @param type 节点类型（可为 null）
     * @return true=子流程节点
     */
    public static boolean isSubprocessType(String type) {
        return type != null && SUBPROCESS_TYPES.contains(type);
    }

    /**
     * 全部节点类型元数据（供前端节点库）
     *
     * @return 元数据清单
     */
    public List<FlowNodeTypeMeta> metas() {
        return metas;
    }

    /**
     * 注册并校验全部实现（替换式：清单即全量，内置 12 种缺一即失败）
     *
     * @param beans 节点实现集合
     */
    void registerAll(Iterable<FlowNodeHandler> beans) {
        Map<String, FlowNodeHandler> collected = new LinkedHashMap<>();
        for (var handler : beans) {
            var type = handler.type();
            if (type == null || type.isBlank()) {
                throw new IllegalStateException("工作流节点未声明类型: " + handler.getClass().getName());
            }
            if (!BUILTIN_TYPES.contains(type) && !type.startsWith(BIZ_PREFIX)) {
                throw new IllegalStateException("工作流节点类型[" + type + "]不是内置类型，且未使用 "
                        + BIZ_PREFIX + " 前缀（业务扩展用 biz:{模块}:{节点}）: " + handler.getClass().getName());
            }
            if (handler.propertySchema() == null) {
                throw new IllegalStateException("工作流节点[" + type + "]属性 schema 不能为 null（可返回空清单）");
            }
            var existing = collected.putIfAbsent(type, handler);
            if (existing != null) {
                throw new IllegalStateException("工作流节点类型[" + type + "]重复注册: "
                        + existing.getClass().getName() + " 与 " + handler.getClass().getName());
            }
        }
        var missing = new LinkedHashSet<>(BUILTIN_TYPES);
        missing.removeAll(collected.keySet());
        if (!missing.isEmpty()) {
            throw new IllegalStateException("内置工作流节点缺失: " + missing);
        }
        this.handlers.clear();
        this.handlers.putAll(collected);
        //启动期收集是容器全量，不含插件动态注册的节点，归属表随之清空
        this.owners.clear();
        rebuildMetas();
    }

    /**
     * 插件运行时注册节点（必须使用 biz: 前缀）
     *
     * @param owner   插件ID（注册表据此在插件停用时注销）
     * @param handler 节点实现
     */
    public synchronized void register(String owner, FlowNodeHandler handler) {
        var type = handler.type();
        if (type == null || type.isBlank()) {
            throw new IllegalStateException("工作流节点未声明类型: " + handler.getClass().getName());
        }
        if (!type.startsWith(BIZ_PREFIX)) {
            throw new IllegalStateException("插件工作流节点类型[" + type + "]必须使用 " + BIZ_PREFIX
                    + " 前缀（业务扩展用 biz:{模块}:{节点}）: " + handler.getClass().getName());
        }
        if (handler.propertySchema() == null) {
            throw new IllegalStateException("工作流节点[" + type + "]属性 schema 不能为 null（可返回空清单）");
        }
        var existing = handlers.get(type);
        if (existing != null) {
            throw new IllegalStateException("工作流节点类型[" + type + "]重复注册: "
                    + existing.getClass().getName() + " 与 " + handler.getClass().getName());
        }
        handlers.put(type, handler);
        owners.put(type, owner);
        rebuildMetas();
        log.info("插件[{}]注册工作流节点[{}]", owner, type);
    }

    /**
     * 按插件注销其注册的全部节点（插件停用/卸载时由管理器调用）
     *
     * @param owner 插件ID
     */
    public synchronized void unregisterOwner(String owner) {
        if (owner == null) {
            return;
        }
        var removed = new ArrayList<String>();
        for (var iterator = owners.entrySet().iterator(); iterator.hasNext(); ) {
            var entry = iterator.next();
            if (owner.equals(entry.getValue())) {
                handlers.remove(entry.getKey());
                removed.add(entry.getKey());
                iterator.remove();
            }
        }
        if (!removed.isEmpty()) {
            rebuildMetas();
            log.info("插件[{}]注销工作流节点{}", owner, removed);
        }
    }

    private void rebuildMetas() {
        var list = new ArrayList<FlowNodeTypeMeta>();
        for (var handler : handlers.values()) {
            list.add(new FlowNodeTypeMeta(handler.type(), handler.displayName(), handler.group(),
                    handler.type().startsWith(BIZ_PREFIX) ? "biz" : "builtin", handler.propertySchema()));
        }
        list.sort(Comparator.comparing(FlowNodeTypeMeta::group).thenComparing(FlowNodeTypeMeta::displayName));
        this.metas = List.copyOf(list);
        log.info("工作流节点注册完成：共 {} 个（内置 {}，业务扩展 {}）", list.size(),
                list.stream().filter(m -> "builtin".equals(m.origin())).count(),
                list.stream().filter(m -> "biz".equals(m.origin())).count());
    }
}
