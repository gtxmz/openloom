package com.openloom.core.service.impl.msg;

import com.openloom.core.domain.msg.MsgPushResult;
import com.openloom.core.domain.msg.workwechat.pushmsg.MpNews;
import com.openloom.core.domain.msg.workwechat.pushmsg.WorkwechatSendResult;
import com.openloom.core.service.impl.bizDesign.ContentSanitizerProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 企业微信推送结果转换与 mpnews 出口净化测试。
 *
 * <p>钉住两点：企微专属字段（invaliduser 等）只能进 raw 不被丢弃；出口净化必须产出新对象，
 * 不得改写调用方传入的图文正文。</p>
 */
class WorkWechatResultConvertTest {

    private final WorkWeChatPushService service = new WorkWeChatPushService();

    {
        service.contentSanitizer = new ContentSanitizerProvider();
    }

    @Test
    void successResultKeepsMessageIdAndRawFields() {
        var wx = new WorkwechatSendResult();
        wx.setErrcode(0);
        wx.setMsgid("msg-1");
        wx.setInvaliduser("u1|u2");
        wx.setUnlicenseduser("u3");

        MsgPushResult result = service.toResult(wx);

        assertTrue(result.success());
        assertEquals("msg-1", result.messageId());
        assertEquals("u1|u2", result.raw().get("invaliduser"));
        assertEquals("u3", result.raw().get("unlicenseduser"));
    }

    @Test
    void failureResultKeepsErrorCode() {
        var wx = new WorkwechatSendResult();
        wx.setErrcode(40001);
        wx.setErrmsg("invalid credential");

        MsgPushResult result = service.toResult(wx);

        assertFalse(result.success());
        assertEquals(40001, result.errorCode());
        assertEquals("invalid credential", result.errorMessage());
    }

    @Test
    void nullResultIsFailure() {
        MsgPushResult result = service.toResult((WorkwechatSendResult) null);

        assertFalse(result.success());
        assertTrue(result.errorMessage().contains("为空"));
    }

    @Test
    void sanitizeMpNewsDoesNotMutateInput() {
        var raw = new MpNews();
        raw.setTitle("标题");
        raw.setContent("<script>alert(1)</script>正文");

        var sanitized = service.sanitizeMpNews(List.of(raw));

        assertEquals("<script>alert(1)</script>正文", raw.getContent());
        assertNotSame(raw, sanitized.get(0));
        assertEquals("标题", sanitized.get(0).getTitle());
        assertFalse(sanitized.get(0).getContent().contains("script"));
        assertTrue(sanitized.get(0).getContent().contains("正文"));
    }
}
