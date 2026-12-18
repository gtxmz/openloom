package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiChatRecordListDTO;
import com.openloom.core.domain.ai.AiChatRecordQuery;
import com.openloom.core.domain.ai.AiChatRecordUserDTO;
import com.openloom.core.domain.ai.AiChatRecordUserQuery;
import com.openloom.core.domain.ai.AiChatSessionListDTO;
import com.openloom.core.domain.ai.AiChatSessionQuery;
import com.openloom.core.domain.ai.SysAiChatMessageDTO;
import com.openloom.core.domain.ai.SysAiChatMessageEntity;
import com.openloom.core.domain.ai.SysAiChatSessionEntity;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * AI聊天会话服务
 * 负责会话与消息的持久化，用户仅能访问自己的会话
 */
public interface IAiChatSessionService {
    /**
     * 创建会话（标题取首问前若干字符）
     *
     * @param appId  所属应用id
     * @param pageId 发起对话的动态页面id
     * @param userId 会话归属用户id
     * @param title  会话标题
     * @return 会话实体
     */
    @NonNull
    SysAiChatSessionEntity createSession(Long appId, Long pageId, Long userId, String title);

    /**
     * 获取归属指定用户的会话（不存在或不属于该用户时抛出异常）
     *
     * @param sessionId 会话id
     * @param userId    用户id
     * @return 会话实体
     */
    @NonNull
    SysAiChatSessionEntity getOwnSession(Long sessionId, Long userId);

    /**
     * 获取指定用户在某动态页面/应用下的会话分页列表（按最后对话时间倒序）
     *
     * @param query  查询条件
     * @param userId 用户id
     * @return 会话分页列表
     */
    @NonNull
    EasyPageResult<AiChatSessionListDTO> getPageList(AiChatSessionQuery query, Long userId);

    /**
     * 获取会话消息列表（按序号升序，最多返回最近若干条）
     *
     * @param sessionId 会话id
     * @param userId    用户id（校验会话归属）
     * @return 消息列表
     */
    @NonNull
    List<SysAiChatMessageDTO> getMessages(Long sessionId, Long userId);

    /**
     * 获取会话历史消息（供组装对话上下文，按序号升序，最多返回最近若干条）
     *
     * @param sessionId 会话id
     * @param limit     条数上限
     * @return 消息列表（时间升序）
     */
    @NonNull
    List<SysAiChatMessageEntity> getHistoryMessages(Long sessionId, int limit);

    /**
     * 新增用户消息（会话内序号递增，同步更新会话最后对话时间）
     *
     * @param sessionId 会话id
     * @param content   消息内容
     * @return 本条消息的序号（助手回复的序号为其+1）
     */
    @NonNull
    Integer addUserMessage(Long sessionId, String content);

    /**
     * 保存助手消息（流式完成/中断/失败时落库，调用方负责事务）
     *
     * @param message 消息实体（字段需完整填充）
     * @return 本条消息的序号
     */
    @NonNull
    Integer saveAssistantMessage(SysAiChatMessageEntity message);

    /**
     * 删除会话及其全部消息（仅会话归属用户可删）
     *
     * @param sessionId 会话id
     * @param userId    用户id
     */
    void deleteSession(Long sessionId, Long userId);

    /**
     * 获取指定应用下的全部用户会话分页列表（管理端，按最后对话时间倒序）
     *
     * @param query 查询条件（应用id必填）
     * @return 会话分页列表（含用户姓名与消息条数）
     */
    @NonNull
    EasyPageResult<AiChatRecordListDTO> getRecordPageList(AiChatRecordQuery query);

    /**
     * 分页枚举指定应用下所有有聊天记录的人员（管理端，支持按姓名全量搜索）
     *
     * @param query 查询条件（应用id必填）
     * @return 人员分页列表（含用户姓名）
     */
    @NonNull
    EasyPageResult<AiChatRecordUserDTO> getRecordUserPageList(AiChatRecordUserQuery query);

    /**
     * 获取会话消息列表（管理端，不校验归属，单次最多返回最近500条，按序号升序）
     *
     * @param sessionId 会话id
     * @return 消息列表
     */
    @NonNull
    List<SysAiChatMessageDTO> getRecordMessages(Long sessionId);

    /**
     * 删除会话及其全部消息（管理端，不校验归属）
     *
     * @param sessionId 会话id
     */
    void deleteRecordSession(Long sessionId);
}
