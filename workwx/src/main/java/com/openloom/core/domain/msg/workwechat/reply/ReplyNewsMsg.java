package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 回复图文消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyNewsMsg extends ReplyMsg {
    List<ReplyNews> replyNewsList;

    @Override
    public String toXmlString() {
        if (ListUtils.isEmpty(replyNewsList)) {
            throw new ArgumentException("图文消息列表不能为空");
        }
        if (msgType != ReplyMsgType.news) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyNewsMsg");
        }
        var document = createDocument();
        var articleCount = document.createElement("ArticleCount");
        articleCount.setTextContent(String.valueOf(replyNewsList.size()));
        document.appendChild(articleCount);
        var articles = document.createElement("Articles");
        for (var news : replyNewsList) {
            var item = document.createElement("item");
            var title = document.createElement("Title");
            title.setTextContent(news.getTitle());
            item.appendChild(title);
            if (StringUtils.isNotEmpty(news.getDescription())) {
                var description = document.createElement("Description");
                description.setTextContent(news.getDescription());
                item.appendChild(description);
            }
            if (StringUtils.isNotEmpty(news.getPicurl())) {
                var picUrl = document.createElement("PicUrl");
                picUrl.setTextContent(news.getPicurl());
                item.appendChild(picUrl);
            }
            if (StringUtils.isNotEmpty(news.getUrl())) {
                var url = document.createElement("Url");
                url.setTextContent(news.getUrl());
                item.appendChild(url);
            }
            articles.appendChild(item);
        }
        document.appendChild(articles);
        return documentToString(document);
    }
}
