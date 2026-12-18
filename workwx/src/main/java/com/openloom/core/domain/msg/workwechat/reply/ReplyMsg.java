package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.utils.AssertUtils;
import lombok.Data;
import org.w3c.dom.Document;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 被动回复消息的父类
 */
@Data
public abstract class ReplyMsg {
    //接收消息的用户ID（工号）
    private String userId;
    //企业ID
    private String corpId;
    //消息创建时间
    private LocalDateTime createTime;
    //消息类型
    protected ReplyMsgType msgType;

    public abstract String toXmlString();

    /**
     * 创建文档对象
     */
    protected Document createDocument() {
        try {
            AssertUtils.notEmpty(this.userId,"userId不能为空");
            AssertUtils.notEmpty(this.corpId,"corpId不能为空");
            AssertUtils.notNull(this.createTime,"createTime不能为空");
            AssertUtils.notNull(this.msgType,"msgType不能为空");
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            DocumentBuilder db = factory.newDocumentBuilder();
            Document document = db.newDocument();
            document.setXmlStandalone(true);
            var toUserName = document.createElement("ToUserName");
            toUserName.setTextContent(this.userId);
            document.appendChild(toUserName);
            var fromUserName = document.createElement("FromUserName");
            fromUserName.setTextContent(this.corpId);
            document.appendChild(fromUserName);
            var createTime = document.createElement("CreateTime");
            createTime.setTextContent(String.valueOf((int) (this.createTime.toEpochSecond(ZoneOffset.of("+8")))));
            document.appendChild(createTime);
            var msgType = document.createElement("MsgType");
            msgType.setTextContent(this.msgType.name());
            document.appendChild(msgType);
            return document;
        } catch (Throwable e) {
            throw new RuntimeException("创建xml document失败", e);
        }
    }

    protected String documentToString(Document document) {
        try {
            // 创建TransformerFactory对象
            TransformerFactory tff = TransformerFactory.newInstance();
            // 创建 Transformer对象
            Transformer tf = tff.newTransformer();
            // 输出内容是否使用换行
            tf.setOutputProperty(OutputKeys.INDENT, "yes");
            StringWriter stringWriter = new StringWriter();
            tf.transform(new DOMSource(document), new StreamResult(stringWriter));
            return stringWriter.toString();
        } catch (Throwable e) {
            throw new RuntimeException("将xml document转换为字符串失败", e);
        }
    }
}
