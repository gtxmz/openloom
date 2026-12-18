package com.openloom.core.service.impl.ai;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.ai.AiChatSendDTO;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.util.ConsumerEx;
import org.noear.solon.web.sse.SseEmitter;
import org.noear.solon.web.sse.SseEvent;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.ai.AiChatService;
import com.openloom.core.kernel.common.ApiResult;

/**
 * AI对话错误帧钉子：对话准备阶段的异常（应用停用、未登录、页面无权限等）必须在SSE端点内
 * 就地捕获并转为error帧下发，不允许外抛。
 *
 * <p>背景：外抛的异常经全局过滤器的 ctx.render(ApiResult) 返回，而 Solon 按请求 Accept
 * （text/event-stream）将其渲染为SSE形态（data:{"code":401,...}）。前端SSE客户端 onopen
 * 按JSON协议判定格式不命中，整帧以"未知type"被静默忽略，流随即关闭，界面表现为助手消息
 * "（无内容）"——用户得不到停用提示。转error帧后走 onmessage 的 error 分支，前端渲染
 * 红色错误气泡。errorStream 为私有方法，用反射直测：SseEmitter 未挂载 eventHandler 前
 * send 的事件进 eventCached，手动触发 onInited 回调即可收集实际下发的帧文本。无需数据库与容器。</p>
 */
class AiChatErrorStreamTest {

    /**
     * 业务异常：错误文案原样透传（应用停用提示依赖此路径送达用户），且仅一帧、发完即关流
     */
    @Test
    void businessExceptionBecomesSingleErrorFrame() throws Throwable {
        var emitter = errorStreamOf(new ArgumentException("当前应用已停用，请联系管理员"));
        var frames = framesOf(emitter);
        assertEquals(1, frames.size(), frames.toString());
        var frame = frames.getFirst();
        assertTrue(frame.startsWith("data:"), frame);
        assertTrue(frame.contains("\"type\":\"error\""), frame);
        assertTrue(frame.contains("\"content\":\"当前应用已停用，请联系管理员\""), frame);
        assertTrue(emitter.isCompleted(), "错误帧下发后应关闭流");
    }

    /**
     * 未知异常：不透传原始信息（可能含内部细节），统一提示"系统异常，请稍后重试"
     */
    @Test
    void unknownExceptionBecomesGenericMessage() throws Throwable {
        var emitter = errorStreamOf(new IllegalStateException("jdbc:mysql://127.0.0.1:3306/demo 连接失败"));
        var frames = framesOf(emitter);
        assertEquals(1, frames.size(), frames.toString());
        var frame = frames.getFirst();
        assertTrue(frame.contains("\"content\":\"系统异常，请稍后重试\""), frame);
        assertFalse(frame.contains("jdbc:mysql"), frame);
        assertFalse(frame.contains("127.0.0.1"), frame);
        assertTrue(emitter.isCompleted(), "错误帧下发后应关闭流");
    }

    /**
     * 包装层钉死：send() 准备阶段抛出的任何Throwable都必须转为error帧而非外抛——外抛即回到
     * "（无内容）"静默路径。无容器环境下第一道校验即抛类初始化错误（Solon.cfg()无配置），
     * 真实运行环境为未登录、应用停用、页面无权限等，均不出现在返回值之外
     */
    @Test
    void sendWrapsPrepareFailureIntoErrorFrame() throws Throwable {
        var emitter = assertDoesNotThrow(() -> new AiChatService().send(new AiChatSendDTO()));
        triggerOnInited(emitter);
        var frames = framesOf(emitter);
        assertEquals(1, frames.size(), frames.toString());
        var frame = frames.getFirst();
        assertTrue(frame.startsWith("data:"), frame);
        assertTrue(frame.contains("\"type\":\"error\""), frame);
        assertFalse(frame.contains("\"content\":\"\""), frame);
        assertTrue(emitter.isCompleted(), "错误帧下发后应关闭流");
    }

    // ===================== 辅助 =====================

    /**
     * 反射调用私有 errorStream 并触发初始化回调（帧落入 eventCached）
     *
     * @param e 对话准备阶段异常
     * @return 已下发错误帧的SSE发射器
     */
    private static SseEmitter errorStreamOf(Throwable e) throws Throwable {
        var method = AiChatService.class.getDeclaredMethod("errorStream", Throwable.class);
        method.setAccessible(true);
        var emitter = (SseEmitter) method.invoke(new AiChatService(), e);
        triggerOnInited(emitter);
        return emitter;
    }

    /**
     * 手动触发 onInited 回调（无容器环境下替代框架的流初始化）
     *
     * @param emitter SSE发射器
     */
    @SuppressWarnings("unchecked")
    private static void triggerOnInited(SseEmitter emitter) throws Throwable {
        var field = SseEmitter.class.getDeclaredField("onInited");
        field.setAccessible(true);
        var onInited = (ConsumerEx<SseEmitter>) field.get(emitter);
        assertNotNull(onInited, "errorStream 未注册 onInited：错误帧将无法下发");
        onInited.accept(emitter);
    }

    /**
     * 读取未初始化发射器中缓存的已发送帧文本
     *
     * @param emitter SSE发射器
     * @return 帧文本列表（data: 前缀 + 帧JSON）
     */
    @SuppressWarnings("unchecked")
    private static List<String> framesOf(SseEmitter emitter) throws Exception {
        var field = SseEmitter.class.getDeclaredField("eventCached");
        field.setAccessible(true);
        var cached = (List<SseEvent>) field.get(emitter);
        return cached.stream().map(SseEvent::toString).toList();
    }
}
