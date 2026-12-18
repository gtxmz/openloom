package com.openloom.core.controller.dataflow;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.dataflow.notify.NotifyChannelTypeMeta;
import com.openloom.core.dataflow.notify.NotifyChannelTypeRegistry;
import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelDTO;
import com.openloom.core.service.dataflow.INotifyChannelService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 数据处理流通知渠道管理：渠道实例 CRUD 与渠道类型元数据（渠道管理弹窗按类型参数表单动态渲染）。
 *
 * @since 0.0.1
 */
@Controller
@Mapping("/dataflow")
@Post
@Valid
public class NotifyChannelController {
    /**
     * 渠道实例服务
     */
    @Inject
    private INotifyChannelService notifyChannelService;
    /**
     * 渠道类型注册表
     */
    @Inject
    private NotifyChannelTypeRegistry typeRegistry;

    /**
     * 渠道实例列表
     *
     * @return 渠道清单
     */
    @Mapping("/notifyChannel/list")
    @AuthPerm(Perms.DATAFLOW_NOTIFY_CHANNEL_LIST)
    public List<SysDataflowNotifyChannelDTO> list() {
        return notifyChannelService.list();
    }

    /**
     * 渠道类型元数据（含各类型参数表单）
     *
     * @return 类型清单
     */
    @Mapping("/notifyChannel/types")
    @AuthPerm(Perms.DATAFLOW_NOTIFY_CHANNEL_LIST)
    public List<NotifyChannelTypeMeta> types() {
        return typeRegistry.metas();
    }

    /**
     * 新增或更新渠道实例
     *
     * @param dto 渠道配置
     * @return 渠道ID
     */
    @Mapping("/notifyChannel/save")
    @AuthPerm(Perms.DATAFLOW_NOTIFY_CHANNEL_EDIT)
    @Log(module = "数据处理流通知渠道", businessType = BusinessType.UPDATE)
    public Long save(SysDataflowNotifyChannelDTO dto) {
        return notifyChannelService.save(dto);
    }

    /**
     * 删除渠道实例
     *
     * @param id 渠道ID
     */
    @Mapping("/notifyChannel/delete")
    @AuthPerm(Perms.DATAFLOW_NOTIFY_CHANNEL_DELETE)
    @Log(module = "数据处理流通知渠道", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "渠道ID不能为空") Long id) {
        notifyChannelService.delete(id);
    }
}
