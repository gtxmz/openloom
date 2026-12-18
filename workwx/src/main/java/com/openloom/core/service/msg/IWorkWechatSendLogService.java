package com.openloom.core.service.msg;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.log.SysWorkWechatSendLogDTO;
import com.openloom.core.domain.log.SysWorkWechatSendLogEntity;
import com.openloom.core.domain.log.SysWorkWechatSendLogQuery;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

/**
 * 企业微信主动发送消息日志服务：写入失败不影响消息发送
 */
public interface IWorkWechatSendLogService {
    /**
     * 写入一条发送日志（失败静默，不影响推送主流程）
     *
     * @param entry 日志实体
     */
    void add(SysWorkWechatSendLogEntity entry);

    /**
     * 分页查询发送日志（列表不返回请求体与响应体）
     *
     * @param query 查询条件
     * @return 分页结果
     */
    EasyPageResult<SysWorkWechatSendLogDTO> queryByPage(@NotNull(message = "请求参数不能为空") @Validated SysWorkWechatSendLogQuery query);

    /**
     * 查询发送日志详情（含请求体与响应体）
     *
     * @param id 日志ID
     * @return 日志详情
     */
    SysWorkWechatSendLogDTO getDetail(@NotNull(message = "id不能为null") Long id);
}
