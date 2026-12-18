package com.openloom.core.controller.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.ai.AiChatSendDTO;
import com.openloom.core.domain.ai.AiChatSessionListDTO;
import com.openloom.core.domain.ai.AiChatSessionQuery;
import com.openloom.core.domain.ai.AiChatTestDTO;
import com.openloom.core.domain.ai.SysAiChatMessageDTO;
import com.openloom.core.service.ai.IAiChatService;
import com.openloom.core.service.ai.IAiChatSessionService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import org.noear.solon.web.sse.SseEmitter;

import java.util.List;

/**
 * AI对话
 * 用户侧接口（send/sessions/messages/deleteSession/image）走登录+动态页面权限校验链，不设操作日志（防刷）
 */
@Controller
@Mapping("/aiChat")
@Valid
@XSlf4j
@Post
public class AiChatController {
    @Inject
    private IAiChatService aiChatService;
    @Inject
    private IAiChatSessionService aiChatSessionService;

    /**
     * 发起对话（SSE流式返回；校验应用状态、动态页面访问权限与组件绑定关系，消息持久化到会话）
     *
     * @param dto 对话入参
     * @return SSE事件发送器
     */
    @Mapping("/send")
    public SseEmitter send(@Validated @NotNull(message = "参数不能为null") AiChatSendDTO dto) {
        return aiChatService.send(dto);
    }

    /**
     * 试聊（管理端调试用，草稿应用也可试，不落会话）
     *
     * @param dto 试聊入参
     * @return SSE事件发送器
     */
    @Mapping("/test")
    @AuthPerm(Perms.AI_APP_EDIT)
    public SseEmitter test(@Validated @NotNull(message = "参数不能为null") AiChatTestDTO dto) {
        return aiChatService.test(dto);
    }

    /**
     * 分页查询当前用户的会话列表
     *
     * @param query 查询条件
     * @return 会话分页列表
     */
    @Mapping("/sessions")
    public EasyPageResult<AiChatSessionListDTO> sessions(AiChatSessionQuery query) {
        return aiChatSessionService.getPageList(query, AuthSupport.getLoginIdNotNull());
    }

    /**
     * 查询会话消息列表（仅会话归属用户可查）
     *
     * @param sessionId 会话id
     * @return 消息列表
     */
    @Mapping("/messages")
    public List<SysAiChatMessageDTO> messages(@NotNull(message = "会话ID不能为空") Long sessionId) {
        return aiChatSessionService.getMessages(sessionId, AuthSupport.getLoginIdNotNull());
    }

    /**
     * 删除会话及其全部消息（仅会话归属用户可删）
     *
     * @param sessionId 会话id
     */
    @Mapping("/deleteSession")
    public void deleteSession(@NotNull(message = "会话ID不能为空") Long sessionId) {
        aiChatSessionService.deleteSession(sessionId, AuthSupport.getLoginIdNotNull());
    }

    /**
     * 输出检索引用配图的文件流（校验登录、动态页面访问权限与图片归属）
     *
     * @param imageId 图片文件id
     * @param pageId  发起界面的动态页面id
     */
    @Get
    @Mapping("/image")
    public void image(@NotNull(message = "图片ID不能为空") Long imageId, @NotNull(message = "页面ID不能为空") Long pageId) {
        aiChatService.writeReferenceImage(imageId, pageId);
    }
}
