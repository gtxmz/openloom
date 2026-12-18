package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiChatRecordListDTO;
import com.openloom.core.domain.ai.AiChatRecordQuery;
import com.openloom.core.domain.ai.AiChatRecordUserDTO;
import com.openloom.core.domain.ai.AiChatRecordUserQuery;
import com.openloom.core.domain.ai.SysAiChatMessageDTO;
import com.openloom.core.service.ai.IAiChatService;
import com.openloom.core.service.ai.IAiChatSessionService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

/**
 * AI聊天记录
 * 管理端接口（AI应用管理-聊天记录查看），按应用维度查询租户内全部用户的会话与消息
 */
@Controller
@Mapping("/aiChatRecord")
@Valid
@XSlf4j
@Post
public class AiChatRecordController {
    @Inject
    private IAiChatService aiChatService;
    @Inject
    private IAiChatSessionService aiChatSessionService;

    /**
     * 分页查询应用下的会话列表（管理端，回填会话归属用户姓名与消息条数）
     *
     * @param query 查询条件（应用id必填）
     * @return 会话分页列表
     */
    @Mapping("/list")
    @AuthPerm(Perms.AI_CHAT_LIST)
    public EasyPageResult<AiChatRecordListDTO> list(AiChatRecordQuery query) {
        return aiChatSessionService.getRecordPageList(query);
    }

    /**
     * 分页枚举应用下所有有聊天记录的人员（管理端，按姓名模糊搜索）
     *
     * @param query 查询条件（应用id必填）
     * @return 人员分页列表
     */
    @Mapping("/users")
    @AuthPerm(Perms.AI_CHAT_LIST)
    public EasyPageResult<AiChatRecordUserDTO> users(AiChatRecordUserQuery query) {
        return aiChatSessionService.getRecordUserPageList(query);
    }

    /**
     * 查询会话消息列表（管理端，不校验会话归属；最多返回最近500条）
     *
     * @param sessionId 会话id
     * @return 消息列表
     */
    @Mapping("/messages")
    @AuthPerm(Perms.AI_CHAT_LIST)
    public List<SysAiChatMessageDTO> messages(@NotNull(message = "会话ID不能为空") Long sessionId) {
        return aiChatSessionService.getRecordMessages(sessionId);
    }

    /**
     * 删除会话及其全部消息（管理端，级联删除不可恢复）
     *
     * @param sessionId 会话id
     */
    @Mapping("/delete")
    @AuthPerm(Perms.AI_CHAT_DELETE)
    @Log(businessType = BusinessType.DELETE, module = "AI聊天记录")
    public void delete(@NotNull(message = "会话ID不能为空") Long sessionId) {
        aiChatSessionService.deleteRecordSession(sessionId);
    }

    /**
     * 输出聊天记录检索引用配图的文件流（管理端，仅内嵌托管的图片）
     *
     * @param imageId 图片文件id
     */
    @Get
    @Mapping("/image")
    @AuthPerm(Perms.AI_CHAT_LIST)
    public void image(@NotNull(message = "图片ID不能为空") Long imageId) {
        aiChatService.writeRecordImage(imageId);
    }
}
