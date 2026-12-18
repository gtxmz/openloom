package com.openloom.core.kernel.dynamicTable;

import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

/**
 * 表同步清单收集：启动表结构同步与表结构差异扫描共用，保证两个入口口径一致。
 */
@XSlf4j
public final class TableSyncTableCollector {

    private TableSyncTableCollector() {
    }

    /**
     * 收集全部 provider 声明的实体表清单（实体全名 → 实体类，按实体全名排序）
     *
     * @param context 应用上下文
     * @return 实体全名 → 实体类
     */
    public static Map<String, Class<?>> collectSyncTables(AppContext context) {
        Map<String, Class<?>> tables = new TreeMap<>();
        collectEntries(context).forEach((name, entry) -> tables.put(name, entry.entity()));
        return tables;
    }

    /**
     * 收集 provider 声明并合并重复声明的实体（按实体全名排序；任一 provider 要求强失败则保持强失败）
     *
     * @param context 应用上下文
     * @return 实体全名 → 同步项
     */
    public static Map<String, TableEntry> collectEntries(AppContext context) {
        var providers = new ArrayList<>(context.getBeansOfType(TableSyncProvider.class));
        providers.sort(Comparator.comparing(provider -> provider.getClass().getName()));
        // 按实体全名排序执行，日志与诊断可复现；同名实体只执行一次
        Map<String, TableEntry> tables = new TreeMap<>();
        for (var provider : providers) {
            for (var entity : provider.syncTables()) {
                var entityName = entity.getName();
                var existing = tables.get(entityName);
                if (existing == null) {
                    tables.put(entityName, new TableEntry(entity, provider.fatalOnFailure()));
                } else {
                    log.warn("表[{}]被多个启动同步 provider 声明，按首次声明执行（provider: {}）", entityName, provider.getClass().getName());
                    // 任一提供者要求强失败则保持强失败，避免重复声明稀释原有约束
                    if (provider.fatalOnFailure()) {
                        tables.put(entityName, new TableEntry(entity, true));
                    }
                }
            }
        }
        return tables;
    }

    /**
     * 单个实体的同步项
     *
     * @param entity 实体类
     * @param fatal  同步失败是否阻断启动
     */
    public record TableEntry(Class<?> entity, boolean fatal) {
    }
}
