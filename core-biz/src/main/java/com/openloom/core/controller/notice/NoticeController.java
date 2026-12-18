package com.openloom.core.controller.notice;

import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.notice.*;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 公告与消息通知
 */
@Controller
@Mapping("/notice")
@Post
@XSlf4j
public class NoticeController {
    @Inject
    private INoticeService noticeService;

    /**
     * 获取当前用户的未读公告/消息数量（前端轮询目标）
     */
    @Mapping("/getUnreadCount")
    @AccessLogIgnore
    public ApiResult getUnreadCount() {
        return ApiResult.ok(noticeService.getUnreadCount());
    }

    /**
     * 我的通知分页（按type过滤：公告页/消息页，列表不含正文）
     */
    @Mapping("/getPageList")
    public ApiResult getPageList(NoticePageSortQuery query) {
        return ApiResult.ok(noticeService.getPageList(query));
    }

    /**
     * 通知详情（含正文全文），并自动标记为已读；
     * edit=true且有NOTICE_EDIT权限时为编辑场景：跳过可见性校验、不自动标已读、返回接收人ID供回显；
     * 不传edit（含管理员普通查看）为普通查看：正常可见性+自动标已读
     */
    @Mapping("/getDetail")
    public ApiResult getDetail(@NotNull(message = "id不能为空") Long id, Boolean edit) {
        return ApiResult.ok(noticeService.getDetail(id, AuthSupport.getLoginIdNotNull(), edit));
    }

    /**
     * 设置通知为已读
     */
    @Mapping("/setAsRead")
    public ApiResult setAsRead(@NotNull(message = "noticeId不能为空") Long noticeId) {
        noticeService.setAsRead(noticeId, AuthSupport.getLoginIdNotNull());
        return ApiResult.ok();
    }

    /**
     * 将指定类型的全部可见通知设置为已读
     */
    @Mapping("/setAllAsRead")
    public ApiResult setAllAsRead(@NotNull(message = "类型不能为空") NoticeType type) {
        noticeService.setAllAsRead(type, AuthSupport.getLoginIdNotNull());
        return ApiResult.ok();
    }

    /**
     * 首页最新公告
     */
    @Mapping("/getLatestList")
    public ApiResult getLatestList(NoticeSortQuery query,
                                   @NotNull(message = "数量不能为空")
                                   @Min(value = 1, message = "数量最低为1") Integer num) {
        return ApiResult.ok(noticeService.getLatestList(query, num));
    }

    /**
     * 后台管理列表（租户内全部公告，不受接收范围可见性限制）
     */
    @Mapping("/getManagePageList")
    @AuthPerm(Perms.NOTICE_LIST)
    public ApiResult getManagePageList(NoticePageSortQuery query) {
        return ApiResult.ok(noticeService.getManagePageList(query));
    }

    /**
     * 通知接收人分页（管理端查看某条通知的接收与已读情况）
     * 定向通知：接收人来自物化接收行（用户已删/停用保留行，用户信息可空）；
     * 全员公告：接收人为全体启用用户，已读按is_read=true接收行存在性判定；
     * 可选 account/name 模糊搜索（LIKE，AND关系，空不过滤）
     */
    @Mapping("/getRecipientPageList")
    @AuthPerm(Perms.NOTICE_LIST)
    public ApiResult getRecipientPageList(NoticeRecipientPageQuery query) {
        return ApiResult.ok(noticeService.getRecipientPageList(query));
    }

    /**
     * 发布/更新公告或消息通知（含scopeType/deptIds/userIds）
     *
     * @param dto 通知内容
     */
    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.NOTICE_EDIT)
    @Log(module = "公告与消息通知", businessType = BusinessType.ADD_OR_UPDATE)
    public ApiResult addOrUpdate(SysNoticeDTO dto) {
        noticeService.addOrUpdate(dto);
        return ApiResult.ok();
    }

    /**
     * 启用/停用
     */
    @Mapping("/changeStatus")
    @AuthPerm(Perms.NOTICE_EDIT)
    @Log(module = "公告与消息通知", businessType = BusinessType.UPDATE)
    public ApiResult changeStatus(@NotNull(message = "id不能为空") Long id,
                                  @NotNull(message = "是否启用不能为空") Boolean enable) {
        noticeService.changeStatus(id, enable);
        return ApiResult.ok();
    }

    /**
     * 删除
     */
    @Mapping("/delete")
    @AuthPerm(Perms.NOTICE_DELETE)
    @Log(module = "公告与消息通知", businessType = BusinessType.DELETE)
    public ApiResult delete(@NotNull(message = "id不能为空") Long id) {
        noticeService.delete(id);
        return ApiResult.ok();
    }
}
