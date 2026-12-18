package com.openloom.core.service.msg;

import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoDTO;

import java.util.List;

/**
 * 企业微信应用配置服务：维护企业微信自建应用（企业ID、应用ID、应用密钥、默认应用），
 * 供消息推送与数据处理流「企业微信应用」渠道按应用名称取用。
 *
 * @since 0.0.1
 */
public interface IWorkWeChatAppService {
    /**
     * 应用列表（按排序升序，不返回应用密钥与推送 token）
     *
     * @return 应用清单
     */
    List<SysWorkWechatAppInfoDTO> getList();

    /**
     * 新增应用
     *
     * @param dto 应用配置，应用密钥必填
     * @return 新增应用ID
     */
    Long add(SysWorkWechatAppInfoDTO dto);

    /**
     * 更新应用
     *
     * @param dto 应用配置，应用密钥为空表示不修改
     */
    void update(SysWorkWechatAppInfoDTO dto);

    /**
     * 删除应用（逻辑删除）
     *
     * @param id 应用ID
     */
    void delete(Long id);
}
