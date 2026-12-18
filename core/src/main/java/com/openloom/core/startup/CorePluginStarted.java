package com.openloom.core.startup;

/**
 * 标记核心插件已完成注入器注册与组件扫描。
 * <p>其他模块插件在自身 beanScan 前断言该标记存在：Solon 只提供注入器的写接口，
 * 无法直接查询 @Inject EasyEntityQuery 是否已可用，故用标记 bean 表达启动依赖。</p>
 */
public final class CorePluginStarted {
}
