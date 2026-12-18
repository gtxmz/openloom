package com.openloom.core.service.dataflow;

import com.openloom.core.domain.dataflow.SysDataflowNotifyChannelDTO;

import java.util.List;

/**
 * 数据流通知渠道实例服务：设计期维护渠道（名称/类型/参数），运行期供「消息通知」节点取启用渠道。
 *
 * @since 0.0.1
 */
public interface INotifyChannelService {
    /**
     * 渠道实例列表（含停用项，按名称排序）
     *
     * @return 渠道清单
     */
    List<SysDataflowNotifyChannelDTO> list();

    /**
     * 新增或更新渠道实例
     *
     * @param dto 渠道配置
     * @return 渠道ID
     */
    Long save(SysDataflowNotifyChannelDTO dto);

    /**
     * 删除渠道实例（逻辑删除）
     *
     * @param id 渠道ID
     */
    void delete(Long id);

    /**
     * 取启用渠道（运行时使用）
     *
     * @param id 渠道ID
     * @return 渠道配置
     * @throws com.openloom.common.exception.BusinessException 渠道不存在或已停用时
     */
    SysDataflowNotifyChannelDTO getEnabled(Long id);
}
