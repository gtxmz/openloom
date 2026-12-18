package com.openloom.core.domain.dypage;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 动态页面组件树遍历口径。
 * <p>子组件范围与前端 flattenComponentList 一致：children 及标签/头部/头部右侧/底部四类子容器。
 * 页面分享授权、业务删除引用扫描、视图删除引用扫描共用本遍历，避免各处口径漂移。</p>
 */
public final class DynamicPageComponents {
    private DynamicPageComponents() {
    }

    /**
     * 递归遍历组件树全部节点
     *
     * @param components 组件列表（非列表结构时忽略）
     * @param visitor    节点访问器（每个组件节点调用一次）
     */
    public static void walk(Object components, Consumer<Map<?, ?>> visitor) {
        if (!(components instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> comp)) {
                continue;
            }
            visitor.accept(comp);
            walk(comp.get("children"), visitor);
            walk(comp.get("labelChildren"), visitor);
            walk(comp.get("headerChildren"), visitor);
            walk(comp.get("headerRightChildren"), visitor);
            walk(comp.get("footerChildren"), visitor);
        }
    }
}
