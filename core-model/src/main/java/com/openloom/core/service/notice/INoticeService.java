package com.openloom.core.service.notice;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.notice.NoticePageSortQuery;
import com.openloom.core.domain.notice.NoticeRecipientDTO;
import com.openloom.core.domain.notice.NoticeRecipientPageQuery;
import com.openloom.core.domain.notice.NoticeSortQuery;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.NoticeUnreadCountDTO;
import com.openloom.core.domain.notice.SysNoticeDetailDTO;
import com.openloom.core.domain.notice.SysNoticeListDTO;
import com.openloom.core.domain.notice.SysNoticeDTO;

import java.util.List;

public interface INoticeService {
    /**
     * 获取当前用户的未读公告/消息数量（单条SQL按类型分组统计）
     *
     * @return 未读数量
     */
    NoticeUnreadCountDTO getUnreadCount();

    /**
     * 分页查询当前用户可见的通知（列表不含正文长文本）
     *
     * @param query 查询参数
     * @return 查询结果（分页）
     */
    EasyPageResult<SysNoticeListDTO> getPageList(NoticePageSortQuery query);

    /**
     * 分页查询全部通知（管理端用，不受接收范围可见性限制，列表不含正文长文本）
     *
     * @param query 查询参数
     * @return 查询结果（分页）
     */
    EasyPageResult<SysNoticeListDTO> getManagePageList(NoticePageSortQuery query);

    /**
     * 分页查询某条通知的接收人及已读情况（管理端用，enable不限仅校验存在）
     * 定向通知（DEPT/USER）接收人来自物化接收行（用户已删/停用仍保留行，用户信息可空）；
     * 全员公告（ALL）不物化接收行，接收人为全体启用用户，已读按EXISTS(本人is_read=true接收行)判定
     *
     * @param query 查询参数（noticeId/pageNum/pageSize必填）
     * @return 查询结果（分页，行含账号/姓名/部门名/read/readTime）
     */
    EasyPageResult<NoticeRecipientDTO> getRecipientPageList(NoticeRecipientPageQuery query);

    /**
     * 查询通知详情（含正文全文），并自动标记为已读
     * 仅当edit=true且有NOTICE_EDIT权限时走编辑分支：跳过可见性校验、不自动标已读、还原接收人ID供回显；
     * 其余情况（含管理员普通查看）走正常可见性+自动标已读
     *
     * @param id     通知ID
     * @param userId 用户ID
     * @param edit   是否编辑场景（null/false=普通查看）
     * @return 通知详情（含最后操作人与操作时间），不存在或不可见时返回null
     */
    SysNoticeDetailDTO getDetail(Long id, Long userId, Boolean edit);

    /**
     * 查询最近的通知（首页用，列表不含正文长文本）
     *
     * @param query 查询条件
     * @param num   条数
     * @return 查询结果（列表）
     */
    List<SysNoticeListDTO> getLatestList(NoticeSortQuery query, Integer num);

    /**
     * 发送通知（公告/消息/定时脚本统一入口）
     * 新增：按接收范围解析接收人，全员公开的不落接收记录，指定部门/人员的批量物化接收记录；
     * 编辑（dto.id非空）：接收范围不可变，保留原scopeIds与接收记录，仅更新主表；
     * 审计字段（compId/createBy等）由EasyQueryInterceptor从登录上下文自动填充
     *
     * @param dto 通知内容
     */
    void sendNotice(SysNoticeDTO dto);

    /**
     * 任务被查看后，将当前用户该任务关联的未读待办消息置为已读
     *
     * @param userId 用户ID
     * @param taskId 流程任务ID
     */
    void markFlowTodoReadByTask(Long userId, Long taskId);

    /**
     * 流程实例被查看后，将当前用户该实例关联的未读待办消息置为已读
     *
     * @param userId     用户ID
     * @param instanceId 流程实例ID
     */
    void markFlowTodoReadByInstance(Long userId, Long instanceId);

    /**
     * 撤回任务关联的流程消息（待办/超时提醒等）：待办任务被取消后消息不再有意义，主表与接收行一并删除并失效未读数缓存；
     * 仅处理流程脚本自动推送（source=FLOW）的消息，人工公告/消息不受影响
     *
     * @param taskIds 流程任务ID列表（可为空）
     */
    void revokeFlowMessagesByTasks(List<Long> taskIds);

    /**
     * 新增或更新通知（管理端用，内部改走sendNotice）
     * 编辑时类型/发布范围/接收部门/人员不可变，篡改抛错
     *
     * @param dto 通知内容
     */
    void addOrUpdate(SysNoticeDTO dto);

    /**
     * 更改通知状态
     *
     * @param id     通知的ID
     * @param enable 状态
     */
    void changeStatus(Long id, Boolean enable);

    /**
     * 根据ID删除通知
     *
     * @param id 通知的ID
     */
    void delete(Long id);

    /**
     * 设置通知为已读（幂等）
     *
     * @param noticeId 通知ID
     * @param userId   用户ID
     */
    void setAsRead(Long noticeId, Long userId);

    /**
     * 将指定类型的全部可见通知设置为已读
     *
     * @param type   通知类型
     * @param userId 用户ID
     */
    void setAllAsRead(NoticeType type, Long userId);

    /**
     * 清除创建时间超过指定天数的流程消息（source=FLOW，工作流脚本自动推送），人工发送的公告/消息不受影响
     * 同时删除对应接收行并整体失效未读数缓存
     *
     * @param days 保留天数，删除创建时间早于"当前时间-days"的流程消息，至少为1
     */
    void clearFlowMessages(Integer days);
}
