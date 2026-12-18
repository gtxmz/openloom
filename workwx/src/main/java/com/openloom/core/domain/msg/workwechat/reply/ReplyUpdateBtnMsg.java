package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复更新用户的按钮文案的消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyUpdateBtnMsg extends ReplyMsg {
    //点击卡片按钮后显示的按钮名称
    private String replaceName;

    @Override
    public String toXmlString() {
        AssertUtils.notEmpty(replaceName,"replaceName不能为空");
        if (msgType != ReplyMsgType.update_button) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyUpdateBtnMsg");
        }
        var document = createDocument();
        var button = document.createElement("Button");
        var replaceName = document.createElement("ReplaceName");
        replaceName.setTextContent(this.replaceName);
        button.appendChild(replaceName);
        document.appendChild(button);
        return documentToString(document);
    }
}
