package com.openloom.core.domain.configSync;

/**
 * 配置同步记录的动作类型：一次同步行为对应一条记录，测试区记发起侧、正式区记接收侧。
 * <p>
 * 只覆盖会产生写入或产出同步包的动作；预检、候选比对、认证属于只读前置步骤，不记录。
 */
public enum SyncLogAction {
    /**
     * 导出同步包（测试区，产出离线包文件，不写目标环境）
     */
    EXPORT("导出同步包"),
    /**
     * 在线同步（测试区，推送到目标环境并等待其执行结果）
     */
    EXECUTE("在线同步"),
    /**
     * 接收同步（正式区，被测试区推送并执行整包落库）
     */
    RECEIVE("接收同步"),
    /**
     * 离线包应用（正式区本地，上传同步包后执行落库）
     */
    IMPORT("离线包应用"),
    /**
     * 初始化清零（正式区本地，清空全部业务配置表）
     */
    RESET("初始化清零");

    /**
     * 中文名称（记录列表直接展示）
     */
    private final String label;

    SyncLogAction(String label) {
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
}
