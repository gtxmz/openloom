package com.openloom.core.service.ai;

import com.openloom.core.domain.ai.AiChatSendDTO;
import com.openloom.core.domain.ai.AiChatTestDTO;
import org.jspecify.annotations.NonNull;
import org.noear.solon.web.sse.SseEmitter;

import java.util.List;

/**
 * AI对话服务
 * 校验（应用状态、动态页面访问权限、组件绑定关系）在方法内同步完成，不通过时经error帧下发；
 * 通过后以SSE流式返回，帧协议：meta → references → delta/reasoning* → done/error
 */
public interface IAiChatService {
    /**
     * 发起对话（消息与回答持久化到会话）
     * 要求：应用已发布、当前用户具备动态页面访问权限、页面上配置了该应用的AI组件
     *
     * @param dto 对话入参
     * @return SSE事件发送器
     */
    SseEmitter send(AiChatSendDTO dto);

    /**
     * 试聊（管理端调试用，走完整检索链路但不落会话，草稿应用也可试）
     *
     * @param dto 试聊入参
     * @return SSE事件发送器
     */
    SseEmitter test(AiChatTestDTO dto);

    /**
     * 输出检索引用配图的文件流（校验登录与动态页面访问权限，仅内嵌托管的图片）
     *
     * @param imageId 图片文件id
     * @param pageId  发起界面的动态页面id
     */
    void writeReferenceImage(Long imageId, Long pageId);

    /**
     * 输出聊天记录检索引用配图的文件流（管理端，校验登录，仅内嵌托管的图片）
     *
     * @param imageId 图片文件id
     */
    void writeRecordImage(Long imageId);

    /**
     * 获取动态页面绑定的AI应用id列表（schema扫描结果与用户无关，带缓存，页面变更时按tag失效）
     *
     * @param pageId 动态页面id
     * @return AI应用id列表
     */
    @NonNull
    List<Long> getPageAppIds(Long pageId);
}
