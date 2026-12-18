package com.openloom.core.script;

import lombok.extern.slf4j.XSlf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按记录维护的脚本代次表：每个记录键只保留当前版本一代。
 * <p>
 * 换代即覆盖，旧代失去引用后随类加载器被 GC 卸载；容量超出上限时按最久未用淘汰，
 * 淘汰只导致后续重新编译，不影响执行正确性。
 */
@XSlf4j
public final class ScriptGenerations {
    private static final int LOG_SAMPLE_LIMIT = 5;

    private final ConcurrentHashMap<String, ScriptGeneration> generations = new ConcurrentHashMap<>();

    public ScriptGeneration get(String recordKey) {
        return recordKey == null ? null : generations.get(recordKey);
    }

    public ScriptGeneration put(String recordKey, ScriptGeneration generation) {
        return generations.put(recordKey, generation);
    }

    public boolean remove(String recordKey) {
        return recordKey != null && generations.remove(recordKey) != null;
    }

    public int size() {
        return generations.size();
    }

    /**
     * 超出上限时按最久未用淘汰，直到回到上限以内
     *
     * @param max 代次数量上限
     */
    public void evictIfNeeded(int max) {
        int overflow = generations.size() - max;
        if (overflow <= 0) {
            return;
        }
        List<Map.Entry<String, ScriptGeneration>> entries = new ArrayList<>(generations.entrySet());
        entries.sort(Comparator.comparingLong(entry -> entry.getValue().lastAccessNanos()));
        List<String> samples = new ArrayList<>(Math.min(overflow, LOG_SAMPLE_LIMIT));
        int removed = 0;
        for (Map.Entry<String, ScriptGeneration> entry : entries) {
            if (removed >= overflow) {
                break;
            }
            if (generations.remove(entry.getKey(), entry.getValue())) {
                removed++;
                if (samples.size() < LOG_SAMPLE_LIMIT) {
                    samples.add(entry.getKey());
                }
            }
        }
        if (removed > 0) {
            log.warn("脚本代次超上限({})，已按最久未用淘汰 {} 个，后续调用将重新编译；请评估脚本数量或调大 open-loom.script.max-generations，样例={}",
                    max, removed, samples);
        }
    }
}