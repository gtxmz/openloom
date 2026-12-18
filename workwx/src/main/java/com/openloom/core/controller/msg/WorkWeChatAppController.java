package com.openloom.core.controller.msg;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.msg.workwechat.appinfo.SysWorkWechatAppInfoDTO;
import com.openloom.core.service.msg.IWorkWeChatAppService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * 企业微信应用管理：维护企业微信自建应用配置，供消息推送与数据处理流「企业微信应用」渠道按名称取用。
 * 列表与保存响应均不返回应用密钥。
 *
 * @since 0.0.1
 */
@Controller
@Mapping("/workwxApp")
@Post
@Valid
public class WorkWeChatAppController {
    /**
     * 企业微信应用服务
     */
    @Inject
    private IWorkWeChatAppService workWeChatAppService;

    /**
     * 应用列表（不含应用密钥）
     *
     * @return 应用清单
     */
    @Mapping("/list")
    @AuthPerm(Perms.WORKWX_APP_LIST)
    public List<SysWorkWechatAppInfoDTO> list() {
        return workWeChatAppService.getList();
    }

    /**
     * 新增或更新应用（id 为空为新增）
     *
     * @param dto 应用配置
     * @return 应用ID
     */
    @Mapping("/save")
    @AuthPerm(Perms.WORKWX_APP_EDIT)
    @Log(module = "企业微信应用", businessType = BusinessType.ADD_OR_UPDATE)
    public Long save(@NotNull(message = "参数不能为null") SysWorkWechatAppInfoDTO dto) {
        if (dto.getId() == null) {
            return workWeChatAppService.add(dto);
        }
        workWeChatAppService.update(dto);
        return dto.getId();
    }

    /**
     * 删除应用（逻辑删除）
     *
     * @param id 应用ID
     */
    @Mapping("/delete")
    @AuthPerm(Perms.WORKWX_APP_DELETE)
    @Log(module = "企业微信应用", businessType = BusinessType.DELETE)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        workWeChatAppService.delete(id);
    }
}
