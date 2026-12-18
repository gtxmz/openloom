package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.notice.NoticeScopeType;
import com.openloom.core.domain.notice.NoticeSource;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.user.IUserService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.List;

/**
 * 流程代码任务脚本上下文助手（以 flowScriptAssistant 注入脚本）：提供脚本内常用的人员查询与站内消息发送能力。
 * 站内消息发送上限为每批99人（通知接收人限制），超出自动分批。
 */
@Component
@XSlf4j
public class FlowScriptAssistant {
    @Inject
    private IUserService userService;
    @Inject
    private INoticeService noticeService;

    /**
     * 获取用户姓名（用户不存在时返回null）
     *
     * @param userId 用户ID
     * @return 用户姓名或null
     */
    public String getUserName(Long userId) {
        if (userId == null) {
            return null;
        }
        var users = userService.getByIds(List.of(userId), null);
        return ListUtils.isEmpty(users) ? null : users.getFirst().getName();
    }

    /**
     * 发送站内消息（指定接收人，自动分批）
     *
     * @param userIds   接收人用户ID列表（为空时不发送）
     * @param title     消息标题
     * @param content   消息内容
     * @param routePath 点击消息跳转的前端路由（可为null）
     */
    public void sendSiteMessage(List<Long> userIds, String title, String content, String routePath) {
        sendSiteMessage(userIds, title, content, routePath, null, null);
    }

    /**
     * 发送站内消息并关联流程任务/实例（任务处理类提醒，查看任务或实例后自动已读）
     *
     * @param userIds        接收人用户ID列表（为空时不发送）
     * @param title          消息标题
     * @param content        消息内容
     * @param routePath      点击消息跳转的前端路由（可为null）
     * @param flowTaskId     流程任务ID（可为null）
     * @param flowInstanceId 流程实例ID（可为null）
     */
    public void sendSiteMessage(List<Long> userIds, String title, String content, String routePath,
                                Long flowTaskId, Long flowInstanceId) {
        if (ListUtils.isEmpty(userIds)) {
            return;
        }
        for (var ids : ListUtils.splitList(userIds, 99)) {
            var notice = new SysNoticeDTO();
            notice.setType(NoticeType.MESSAGE);
            //标记为工作流来源：通知管理界面只维护人工发送的内容，流程自动推送的消息不在其中展示
            notice.setSource(NoticeSource.FLOW);
            notice.setTitle(title);
            notice.setContent(content);
            notice.setRoutePath(routePath);
            notice.setScopeType(NoticeScopeType.USER);
            notice.setUserIds(ids);
            notice.setIsPublic(false);
            notice.setFlowTaskId(flowTaskId);
            notice.setFlowInstanceId(flowInstanceId);
            noticeService.sendNotice(notice);
        }
    }

    /**
     * 批量获取用户简要信息（脚本内按需使用）
     *
     * @param userIds 用户ID列表
     * @return 用户简要信息列表（ID/账号/姓名），入参为空时返回空列表
     */
    public List<SimpleSysUserDTO> getUsers(List<Long> userIds) {
        return ListUtils.isEmpty(userIds) ? List.of() : userService.getByIds(userIds, null);
    }
}
