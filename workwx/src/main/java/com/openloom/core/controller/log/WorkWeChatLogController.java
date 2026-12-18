package com.openloom.core.controller.log;

import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.log.SysWorkWechatSendLogQuery;
import com.openloom.core.service.msg.IWorkWechatSendLogService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

@Controller
@Mapping("/log")
@Post
@Valid
@XSlf4j
public class WorkWeChatLogController {
    @Inject
    protected IWorkWechatSendLogService workWechatSendLogService;

    @Mapping("/workwxLog/list")
    @AuthPerm(Perms.LOG_WORKWX_LIST)
    @AccessLogIgnore
    public Object getWorkwxLogList(@NotNull(message = "请求参数不能为空") SysWorkWechatSendLogQuery query) {
        return workWechatSendLogService.queryByPage(query);
    }

    @Mapping("/workwxLog/detail")
    @AuthPerm(Perms.LOG_WORKWX_LIST)
    @AccessLogIgnore
    public Object getWorkwxLogDetail(@NotNull(message = "id不能为空") Long id) {
        return workWechatSendLogService.getDetail(id);
    }
}
