package com.openloom.dataflow.engine.node;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.kernel.plugin.PluginNodeUnavailableException;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 节点注册表：启动期收集容器内全部 {@link NodeHandler} 实现（内置 + 业务扩展），做唯一性与命名分段 fail-fast 校验。
 * <p>命名分段：内置节点占 {@code builtin:} 段，业务扩展必须用 {@code biz:{模块}:{节点}}；撞名或缺前缀直接阻断启动，
 * 与设计器物料的扩展口径一致。</p>
 *
 * @since 0.0.1
 */
@Component
@XSlf4j
public class NodeRegistry {
    /**
     * 内置节点类型前缀
     */
    public static final String BUILTIN_PREFIX = "builtin:";
    /**
     * 业务扩展节点类型前缀
     */
    public static final String BIZ_PREFIX = "biz:";
    /**
     * 类型 → 处理器
     */
    private final Map<String, NodeHandler> handlers = new LinkedHashMap<>();
    /**
     * 类型 → 插件归属（仅插件在运行时动态注册的节点；用于插件停用/卸载时按 owner 注销）
     */
    private final Map<String, String> owners = new LinkedHashMap<>();
    /**
     * 类型元数据清单（按分组+名称排序，供前端节点库）
     */
    private volatile List<NodeTypeMeta> metas = List.of();

    /**
     * 启动期收集并校验全部节点实现（bean 扫描完成后执行）
     */
    @Init
    public void init() {
        collect(org.noear.solon.Solon.context());
    }

    /**
     * 收集指定容器内的全部节点实现（供启动期与测试直接调用）
     *
     * @param context 应用上下文
     */
    public synchronized void collect(AppContext context) {
        Map<String, NodeHandler> collected = new LinkedHashMap<>();
        for (NodeHandler handler : context.getBeansOfType(NodeHandler.class)) {
            String type = handler.type();
            if (type == null || type.isBlank()) {
                throw new IllegalStateException("数据流节点未声明类型: " + handler.getClass().getName());
            }
            if (!type.startsWith(BUILTIN_PREFIX) && !type.startsWith(BIZ_PREFIX)) {
                throw new IllegalStateException("数据流节点类型[" + type + "]必须使用 " + BUILTIN_PREFIX
                        + " 或 " + BIZ_PREFIX + " 前缀（业务扩展用 biz:{模块}:{节点}）: " + handler.getClass().getName());
            }
            if (handler.inputArity() < 0 || handler.outputArity() < 0) {
                throw new IllegalStateException("数据流节点[" + type + "]入/出边数不能为负");
            }
            if (handler.decorative() && (handler.inputArity() != 0 || handler.outputArity() != 0)) {
                throw new IllegalStateException("数据流装饰节点[" + type + "]必须声明 0 入 0 出");
            }
            if (handler.propertySchema() == null) {
                throw new IllegalStateException("数据流节点[" + type + "]属性 schema 不能为 null（可返回空清单）");
            }
            NodeHandler existing = collected.putIfAbsent(type, handler);
            if (existing != null) {
                throw new IllegalStateException("数据流节点类型[" + type + "]重复注册: "
                        + existing.getClass().getName() + " 与 " + handler.getClass().getName());
            }
        }
        this.handlers.clear();
        this.handlers.putAll(collected);
        //启动期收集是容器全量，不含插件动态注册的节点，归属表随之清空
        this.owners.clear();
        rebuildMetas();
        log.info("数据流节点注册完成：共 {} 个（内置 {}，业务扩展 {}）", metas.size(),
                metas.stream().filter(m -> "builtin".equals(m.origin())).count(),
                metas.stream().filter(m -> "biz".equals(m.origin())).count());
    }

    /**
     * 插件运行时注册节点（必须使用 biz: 前缀）
     *
     * @param owner   插件ID（注册表据此在插件停用时注销）
     * @param handler 节点实现
     */
    public synchronized void register(String owner, NodeHandler handler) {
        String type = handler.type();
        validate(type, handler);
        NodeHandler existing = handlers.get(type);
        if (existing != null) {
            throw new IllegalStateException("数据流节点类型[" + type + "]重复注册: "
                    + existing.getClass().getName() + " 与 " + handler.getClass().getName());
        }
        handlers.put(type, handler);
        owners.put(type, owner);
        rebuildMetas();
        log.info("插件[{}]注册数据流节点[{}]", owner, type);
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
        List<String> removed = new ArrayList<>();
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
            log.info("插件[{}]注销数据流节点{}", owner, removed);
        }
    }

    private void validate(String type, NodeHandler handler) {
        if (type == null || type.isBlank()) {
            throw new IllegalStateException("数据流节点未声明类型: " + handler.getClass().getName());
        }
        if (!type.startsWith(BIZ_PREFIX)) {
            throw new IllegalStateException("插件数据流节点类型[" + type + "]必须使用 " + BIZ_PREFIX
                    + " 前缀（业务扩展用 biz:{模块}:{节点}）: " + handler.getClass().getName());
        }
        if (handler.inputArity() < 0 || handler.outputArity() < 0) {
            throw new IllegalStateException("数据流节点[" + type + "]入/出边数不能为负");
        }
        if (handler.decorative() && (handler.inputArity() != 0 || handler.outputArity() != 0)) {
            throw new IllegalStateException("数据流装饰节点[" + type + "]必须声明 0 入 0 出");
        }
        if (handler.propertySchema() == null) {
            throw new IllegalStateException("数据流节点[" + type + "]属性 schema 不能为 null（可返回空清单）");
        }
    }

    private void rebuildMetas() {
        List<NodeTypeMeta> list = new ArrayList<>();
        for (NodeHandler handler : handlers.values()) {
            list.add(new NodeTypeMeta(handler.type(), handler.displayName(), handler.group(),
                    handler.type().startsWith(BIZ_PREFIX) ? "biz" : "builtin",
                    handler.description(), handler.inputArity(), handler.outputArity(),
                    handler.sink(), handler.dryRunnable(), handler.scenes(), handler.previewable(),
                    handler.memResident(), handler.reusableInputs(), handler.reusableOutputs(),
                    handler.propertySchema(), handler.decorative(), handler.write()));
        }
        list.sort(Comparator.comparing(NodeTypeMeta::group).thenComparing(NodeTypeMeta::displayName));
        this.metas = List.copyOf(list);
    }

    /**
     * 按类型取处理器
     *
     * @param type 节点类型
     * @return 处理器
     * @throws PluginNodeUnavailableException 业务扩展节点（biz:）未装载时（插件未启用或未预铺）
     * @throws BusinessException              其它未知类型
     */
    public NodeHandler get(String type) {
        NodeHandler handler = handlers.get(type);
        if (handler == null) {
            if (type != null && type.startsWith(BIZ_PREFIX)) {
                throw new PluginNodeUnavailableException(type,
                        "插件数据流节点类型[" + type + "]的处理器未在本节点装载（插件未启用或尚未预铺完成）");
            }
            throw new BusinessException("未知的数据流节点类型[" + type + "]，请检查定义或确认对应扩展已装载");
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
    public List<String> typesOf(String owner) {
        if (owner == null) {
            return List.of();
        }
        return owners.entrySet().stream().filter(e -> owner.equals(e.getValue()))
                .map(Map.Entry::getKey).toList();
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
     * 全部节点类型元数据（供前端节点库）
     *
     * @return 元数据清单
     */
    public List<NodeTypeMeta> metas() {
        return metas;
    }

    /**
     * 按场景过滤的节点类型元数据（null=全部场景）
     *
     * @param scene 场景
     * @return 适用于该场景的元数据清单
     */
    public List<NodeTypeMeta> metas(NodeScene scene) {
        if (scene == null) {
            return metas;
        }
        return metas.stream().filter(meta -> meta.scenes().contains(scene)).toList();
    }
}
