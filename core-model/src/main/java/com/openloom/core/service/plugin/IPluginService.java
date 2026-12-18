package com.openloom.core.service.plugin;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.plugin.PluginListDTO;
import com.openloom.core.domain.plugin.PluginPrepareStatusDTO;
import com.openloom.core.domain.plugin.PluginPreviewDTO;
import com.openloom.core.domain.plugin.PluginQuery;
import com.openloom.core.domain.plugin.PluginVersionDTO;
import org.jspecify.annotations.NonNull;
import org.noear.solon.core.handle.UploadedFile;

import java.util.List;

/**
 * 插件管理服务：上传安装、升级、启停与卸载；jar 由 H-Spi（solon-hotplug）在进程内加载
 */
public interface IPluginService {

    /**
     * 插件分页列表
     *
     * @param query 查询条件
     * @return 分页结果
     */
    @NonNull
    EasyPageResult<PluginListDTO> getPageList(PluginQuery query);

    /**
     * 插件版本历史（按安装时间倒序）
     *
     * @param pluginId 插件ID
     * @return 版本行清单
     */
    @NonNull
    List<PluginVersionDTO> getVersionList(String pluginId);

    /**
     * 上传预览：只解析 jar 元信息与版本判定，不落盘不落库
     *
     * @param file 上传的 jar
     * @return 预览信息
     */
    @NonNull
    PluginPreviewDTO preview(UploadedFile file);

    /**
     * 安装或升级插件（已启用插件自动走升级流程）
     *
     * @param file              上传的 jar
     * @param enableAfterInstall 新安装时安装后是否立即启用；已启用插件的升级不受此参数影响
     */
    void install(UploadedFile file, boolean enableAfterInstall);

    /**
     * 启用插件（加载并启动 activeVersion）
     *
     * @param pluginId 插件ID
     */
    void enable(String pluginId);

    /**
     * 停用插件（停止、摘除路由与扩展点并卸载类加载器，jar 保留）
     *
     * @param pluginId 插件ID
     */
    void disable(String pluginId);

    /**
     * 卸载插件（先停用，再标记卸载并删除 jar）
     *
     * @param pluginId 插件ID
     */
    void uninstall(String pluginId);

    /**
     * 回滚到保留的历史版本：切换全局激活版本并广播各节点激活
     *
     * @param pluginId      插件ID
     * @param targetVersion 目标版本（必须在保留清单内）
     */
    void rollback(String pluginId, String targetVersion);

    /**
     * 升级准备状态：期望版本与各节点预铺进度（非阻塞查询）
     *
     * @param pluginId 插件ID
     * @return 准备状态
     */
    @NonNull
    PluginPrepareStatusDTO prepareStatus(String pluginId);

    /**
     * 本节点该插件是否已加载
     *
     * @param pluginId 插件ID
     * @return 已加载返回 true
     */
    boolean isLoaded(String pluginId);

    /**
     * 启动恢复：按期望态加载插件并清理失效版本文件（不阻断宿主启动）
     */
    void restoreOnStartup();

    /**
     * 清理失效版本文件：保留集合为各未卸载插件的 activeVersion jar，其余删除或隔离
     */
    void cleanupFiles();
}
