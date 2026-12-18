package com.openloom.core.script.analysis;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 脚本分析场景注册表：按场景标识登记现有 CodeSpec 构建方法。
 * <p>注册动作由上层服务完成，分析内核不直接依赖业务服务，避免基础设施反向依赖。</p>
 */
public final class ScriptAnalysisProfiles {
    /**
     * 业务脚本场景标识
     */
    public static final String BIZ = "BIZ";
    /**
     * 场景标识 → 声明集构建方法
     */
    private static final Map<String, ScriptAnalysisProfile> PROFILES = new ConcurrentHashMap<>();

    private ScriptAnalysisProfiles() {
    }

    /**
     * 登记场景
     *
     * @param scene   场景标识
     * @param profile 声明集构建方法
     */
    public static void register(String scene, ScriptAnalysisProfile profile) {
        PROFILES.put(scene, profile);
    }

    /**
     * 获取场景档案
     *
     * @param scene 场景标识
     * @return 场景档案；未登记返回 null
     */
    public static ScriptAnalysisProfile get(String scene) {
        return scene == null ? null : PROFILES.get(scene);
    }

    /**
     * 判断场景是否支持
     *
     * @param scene 场景标识
     * @return 是否支持
     */
    public static boolean supports(String scene) {
        return scene != null && PROFILES.containsKey(scene);
    }
}
