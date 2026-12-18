package com.openloom.core.kernel.plugin;

/**
 * 插件节点不可用：某节点缺少插件注册的处理器（插件未装载/下载失败/已停用）。
 * <p>由注册表在按类型取处理器时抛出，执行侧据此把流程/数据流降级为等待插件状态，
 * 而不是以「不支持的节点类型」硬失败卡死。</p>
 */
public class PluginNodeUnavailableException extends RuntimeException {
    /**
     * 节点类型
     */
    private final String nodeType;

    /**
     * 构造异常
     *
     * @param nodeType 节点类型
     * @param message  描述
     */
    public PluginNodeUnavailableException(String nodeType, String message) {
        super(message);
        this.nodeType = nodeType;
    }

    /**
     * 节点类型
     *
     * @return 节点类型
     */
    public String nodeType() {
        return nodeType;
    }
}
