package com.openloom.core.controller.plugin;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.plugin.PluginListDTO;
import com.openloom.core.domain.plugin.PluginNodeDTO;
import com.openloom.core.domain.plugin.PluginPrepareStatusDTO;
import com.openloom.core.domain.plugin.PluginPreviewDTO;
import com.openloom.core.domain.plugin.PluginQuery;
import com.openloom.core.domain.plugin.PluginVersionDTO;
import com.openloom.core.service.plugin.IPluginCoordinator;
import com.openloom.core.service.plugin.IPluginService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 插件管理：上传预览、安装/升级、启停与卸载。
 * <p>插件在宿主进程内加载并注册扩展点，属于最高风险操作，全部接口仅超级管理员可用。</p>
 * <p>路径挂在 /master/ 前缀下：集群模式下由 LeaderForwardFilter 透明转发到主节点执行，控制面操作仅主节点受理。</p>
 */
@Controller
@Mapping("/master/plugin")
@Valid
@XSlf4j
@Post
@SuperAdmin
public class PluginController {
    @Inject
    private IPluginService pluginService;
    @Inject
    private IPluginCoordinator pluginCoordinator;

    /**
     * 插件分页列表
     *
     * @param query 查询条件
     * @return 分页结果
     */
    @Mapping("/list")
    public EasyPageResult<PluginListDTO> list(PluginQuery query) {
        return pluginService.getPageList(query);
    }

    /**
     * 插件版本历史
     *
     * @param pluginId 插件ID
     * @return 版本行清单（按安装时间倒序）
     */
    @Mapping("/versions")
    public List<PluginVersionDTO> versions(@NotNull(message = "插件ID不能为空") String pluginId) {
        return pluginService.getVersionList(pluginId);
    }

    /**
     * 上传预览：解析 jar 元信息并判定能否安装（不落盘不落库）
     *
     * @param file 上传的 jar
     * @return 预览信息
     */
    @Mapping("/preview")
    public PluginPreviewDTO preview(UploadedFile file) {
        return pluginService.preview(file);
    }

    /**
     * 安装或升级插件
     *
     * @param file               上传的 jar
     * @param enableAfterInstall 新安装时是否立即启用；已启用插件的升级不受此参数影响
     */
    @Mapping("/install")
    @Log(module = "插件管理", businessType = BusinessType.ADD_OR_UPDATE)
    public void install(UploadedFile file, Boolean enableAfterInstall) {
        pluginService.install(file, Boolean.TRUE.equals(enableAfterInstall));
    }

    /**
     * 启用插件
     *
     * @param pluginId 插件ID
     */
    @Mapping("/enable")
    @Log(module = "插件管理", businessType = BusinessType.UPDATE)
    public void enable(@NotNull(message = "插件ID不能为空") String pluginId) {
        pluginService.enable(pluginId);
    }

    /**
     * 停用插件
     *
     * @param pluginId 插件ID
     */
    @Mapping("/disable")
    @Log(module = "插件管理", businessType = BusinessType.UPDATE)
    public void disable(@NotNull(message = "插件ID不能为空") String pluginId) {
        pluginService.disable(pluginId);
    }

    /**
     * 卸载插件
     *
     * @param pluginId 插件ID
     */
    @Mapping("/uninstall")
    @Log(module = "插件管理", businessType = BusinessType.DELETE)
    public void uninstall(@NotNull(message = "插件ID不能为空") String pluginId) {
        pluginService.uninstall(pluginId);
    }

    /**
     * 节点矩阵：各节点实况与在线状态
     *
     * @param pluginId 插件ID
     * @return 节点行清单
     */
    @Mapping("/nodes")
    public List<PluginNodeDTO> nodes(@NotNull(message = "插件ID不能为空") String pluginId) {
        return pluginCoordinator.listNodes(pluginId);
    }

    /**
     * 升级准备状态：期望版本与各节点预铺进度
     *
     * @param pluginId 插件ID
     * @return 准备状态
     */
    @Mapping("/prepareStatus")
    public PluginPrepareStatusDTO prepareStatus(@NotNull(message = "插件ID不能为空") String pluginId) {
        return pluginService.prepareStatus(pluginId);
    }

    /**
     * 回滚到保留的历史版本
     *
     * @param pluginId      插件ID
     * @param targetVersion 目标版本
     */
    @Mapping("/rollback")
    @Log(module = "插件管理", businessType = BusinessType.UPDATE)
    public void rollback(@NotNull(message = "插件ID不能为空") String pluginId,
                         @NotNull(message = "目标版本不能为空") String targetVersion) {
        pluginService.rollback(pluginId, targetVersion);
    }
}
