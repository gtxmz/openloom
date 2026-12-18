package com.openloom.core.domain.configSync;

/**
 * 同步预检的单行状态：正式区对包内每一行给出的处理结论。
 */
public enum SyncPreviewStatus {
    /**
     * 正式区不存在该行，将新增
     */
    CREATE("新增"),
    /**
     * 正式区存在同 ID 同业务键但内容不同，将覆盖更新
     */
    UPDATE("更新"),
    /**
     * 正式区存在同 ID 且内容完全一致，跳过
     */
    SAME("相同跳过"),
    /**
     * 正式区存在而源侧已不存在（镜像同步将删除该行）
     */
    DELETE("将删除"),
    /**
     * 正式区存在同 ID 但业务键不同（疑似不同配置撞号），阻断本次同步
     */
    CONFLICT("ID冲突"),
    /**
     * 该行依赖的对象不在同步包内且正式区也不存在，阻断本次同步
     */
    MISSING_DEPENDENCY("依赖缺失"),
    /**
     * 该行引用的字典既不在同步包内、正式区也不存在，阻断本次同步
     */
    MISSING_DICT("字典缺失");

    /**
     * 中文名称（预览表直接展示）
     */
    private final String label;

    SyncPreviewStatus(String label) {
        this.label = label;
    }

    /**
     * 获取中文名称
     *
     * @return 中文名称
     */
    public String getLabel() {
        return label;
    }

    /**
     * 是否阻断本次同步（存在任一阻断行即整包拒绝）
     *
     * @return 阻断返回 true
     */
    public boolean isBlocking() {
        return this == CONFLICT || this == MISSING_DEPENDENCY || this == MISSING_DICT;
    }
}
