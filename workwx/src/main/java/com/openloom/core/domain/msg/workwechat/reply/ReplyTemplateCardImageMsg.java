package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.msg.workwechat.pushmsg.TemplateCardImage;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复更新图文展示型卡片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyTemplateCardImageMsg extends ReplyMsg {
    private TemplateCardImage template_card;

    @Override
    public String toXmlString() {
        if (template_card == null) {
            throw new ArgumentException("template_card 不能为空");
        }
        if (msgType != ReplyMsgType.update_template_card) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyTemplateCardImageMsg");
        }
        var document = createDocument();
        var templateCard = document.createElement("TemplateCard");
        if (template_card.getCard_type() != null) {
            var cardType = document.createElement("CardType");
            cardType.setTextContent(template_card.getCard_type().name());
            templateCard.appendChild(cardType);
        }
        if (template_card.getSource() != null) {
            var source = document.createElement("Source");
            if (template_card.getSource().getIcon_url() != null) {
                var iconUrl = document.createElement("IconUrl");
                iconUrl.setTextContent(template_card.getSource().getIcon_url());
                source.appendChild(iconUrl);
            }
            if (template_card.getSource().getDesc() != null) {
                var desc = document.createElement("Desc");
                desc.setTextContent(template_card.getSource().getDesc());
                source.appendChild(desc);
            }
            if (template_card.getSource().getDesc_color() != null) {
                var descColor = document.createElement("DescColor");
                descColor.setTextContent(template_card.getSource().getDesc_color());
                source.appendChild(descColor);
            }
            templateCard.appendChild(source);
        }
        if (template_card.getMain_title() != null) {
            var mainTitle = document.createElement("MainTitle");
            if (template_card.getMain_title().getTitle() != null) {
                var title = document.createElement("Title");
                title.setTextContent(template_card.getMain_title().getTitle());
                mainTitle.appendChild(title);
            }
            if (template_card.getMain_title().getDesc() != null) {
                var desc = document.createElement("Desc");
                desc.setTextContent(template_card.getMain_title().getDesc());
                mainTitle.appendChild(desc);
            }
            templateCard.appendChild(mainTitle);
        }
        if (ListUtils.isNotEmpty(template_card.getHorizontal_content_list())) {
            for (var horizontalContent : template_card.getHorizontal_content_list()) {
                var horizontalContentList = document.createElement("HorizontalContentList");
                if (horizontalContent.getType() != null) {
                    var type = document.createElement("Type");
                    type.setTextContent(horizontalContent.getType().toString());
                    horizontalContentList.appendChild(type);
                }
                if (horizontalContent.getKeyname() != null) {
                    var keyName = document.createElement("KeyName");
                    keyName.setTextContent(horizontalContent.getKeyname());
                    horizontalContentList.appendChild(keyName);
                }
                if (horizontalContent.getValue() != null) {
                    var value = document.createElement("Value");
                    value.setTextContent(horizontalContent.getValue());
                    horizontalContentList.appendChild(value);
                }
                if (horizontalContent.getUrl() != null) {
                    var url = document.createElement("Url");
                    url.setTextContent(horizontalContent.getUrl());
                    horizontalContentList.appendChild(url);
                }
                if (horizontalContent.getMedia_id() != null) {
                    var mediaId = document.createElement("MediaId");
                    mediaId.setTextContent(horizontalContent.getMedia_id());
                    horizontalContentList.appendChild(mediaId);
                }
                if (horizontalContent.getUserid() != null) {
                    var userId = document.createElement("UserId");
                    userId.setTextContent(horizontalContent.getUserid());
                    horizontalContentList.appendChild(userId);
                }
                templateCard.appendChild(horizontalContentList);
            }
        }
        if (ListUtils.isNotEmpty(template_card.getJump_list())){
            for (var jump : template_card.getJump_list()) {
                var jumpList = document.createElement("JumpList");
                if (jump.getType() != null) {
                    var type = document.createElement("Type");
                    type.setTextContent(jump.getType().toString());
                    jumpList.appendChild(type);
                }
                if(jump.getTitle() != null){
                    var title = document.createElement("Title");
                    title.setTextContent(jump.getTitle());
                    jumpList.appendChild(title);
                }
                if (jump.getUrl() != null) {
                    var url = document.createElement("Url");
                    url.setTextContent(jump.getUrl());
                }
                if (jump.getAppid() != null) {
                    var appid = document.createElement("AppId");
                    appid.setTextContent(jump.getAppid());
                    jumpList.appendChild(appid);
                }
                if (jump.getPagepath() != null) {
                    var pagePath = document.createElement("PagePath");
                    pagePath.setTextContent(jump.getPagepath());
                    jumpList.appendChild(pagePath);
                }
                templateCard.appendChild(jumpList);
            }
        }
        if (template_card.getCard_action() != null) {
            var cardAction = document.createElement("CardAction");
            if (template_card.getCard_action().getType() != null) {
                var type = document.createElement("Type");
                type.setTextContent(template_card.getCard_action().getType().toString());
                cardAction.appendChild(type);
            }
            if (template_card.getCard_action().getUrl() != null) {
                var url = document.createElement("Url");
                url.setTextContent(template_card.getCard_action().getUrl());
                cardAction.appendChild(url);
            }
            if (template_card.getCard_action().getAppid() != null) {
                var appid = document.createElement("AppId");
                appid.setTextContent(template_card.getCard_action().getAppid());
                cardAction.appendChild(appid);
            }
            if (template_card.getCard_action().getPagepath() != null) {
                var pagePath = document.createElement("PagePath");
                pagePath.setTextContent(template_card.getCard_action().getPagepath());
                cardAction.appendChild(pagePath);
            }
            templateCard.appendChild(cardAction);
        }
        if(template_card.getCard_image() != null){
            var cardImage = document.createElement("CardImage");
            if (template_card.getCard_image().getUrl() != null) {
                var url = document.createElement("Url");
                url.setTextContent(template_card.getCard_image().getUrl());
                cardImage.appendChild(url);
            }
            if(template_card.getCard_image().getAspect_ratio() != null){
                var aspectRatio = document.createElement("AspectRatio");
                aspectRatio.setTextContent(template_card.getCard_image().getAspect_ratio().toString());
                cardImage.appendChild(aspectRatio);
            }
            templateCard.appendChild(cardImage);
        }
        if(ListUtils.isNotEmpty(template_card.getVertical_content_list())){
            for (var verticalContent : template_card.getVertical_content_list()) {
                var verticalContentList = document.createElement("VerticalContentList");
                if (verticalContent.getTitle() != null) {
                    var title = document.createElement("Title");
                    title.setTextContent(verticalContent.getTitle());
                    verticalContentList.appendChild(title);
                }
                if (verticalContent.getDesc() != null) {
                    var desc = document.createElement("Desc");
                    desc.setTextContent(verticalContent.getDesc());
                    verticalContentList.appendChild(desc);
                }
                templateCard.appendChild(verticalContentList);
            }
        }
        if (template_card.getAction_menu() != null) {
            var actionMenu = document.createElement("ActionMenu");
            if (template_card.getAction_menu().getDesc() != null) {
                var desc = document.createElement("Desc");
                desc.setTextContent(template_card.getAction_menu().getDesc());
                actionMenu.appendChild(desc);
            }
            if (ListUtils.isNotEmpty(template_card.getAction_menu().getAction_list())) {
                for (var action : template_card.getAction_menu().getAction_list()) {
                    var actionList = document.createElement("ActionList");
                    if (action.getKey() != null) {
                        var key = document.createElement("Key");
                        key.setTextContent(action.getKey());
                        actionList.appendChild(key);
                    }
                    if (action.getText() != null) {
                        var text = document.createElement("Text");
                        text.setTextContent(action.getText());
                        actionList.appendChild(text);
                    }
                    actionMenu.appendChild(actionList);
                }
            }
            templateCard.appendChild(actionMenu);
        }
        if (template_card.getQuote_area() != null) {
            var quoteArea = document.createElement("QuoteArea");
            if (template_card.getQuote_area().getType() != null) {
                var type = document.createElement("Type");
                type.setTextContent(template_card.getQuote_area().getType().toString());
                quoteArea.appendChild(type);
            }
            if (template_card.getQuote_area().getUrl() != null) {
                var url = document.createElement("Url");
                url.setTextContent(template_card.getQuote_area().getUrl());
                quoteArea.appendChild(url);
            }
            if (template_card.getQuote_area().getAppid() != null) {
                var appid = document.createElement("AppId");
                appid.setTextContent(template_card.getQuote_area().getAppid());
                quoteArea.appendChild(appid);
            }
            if (template_card.getQuote_area().getPagepath() != null) {
                var pagePath = document.createElement("PagePath");
                pagePath.setTextContent(template_card.getQuote_area().getPagepath());
                quoteArea.appendChild(pagePath);
            }
            if (template_card.getQuote_area().getQuote_text() != null) {
                var quoteText = document.createElement("QuoteText");
                quoteText.setTextContent(template_card.getQuote_area().getQuote_text());
                quoteArea.appendChild(quoteText);
            }
            if (template_card.getQuote_area().getTitle() != null) {
                var title = document.createElement("Title");
                title.setTextContent(template_card.getQuote_area().getTitle());
                quoteArea.appendChild(title);
            }
            templateCard.appendChild(quoteArea);
        }
        if (template_card.getImage_text_area() != null) {
            var imageTextArea = document.createElement("ImageTextArea");
            if(template_card.getImage_text_area().getType() != null){
                var type = document.createElement("Type");
                type.setTextContent(template_card.getImage_text_area().getType().toString());
                imageTextArea.appendChild(type);
            }
            if(template_card.getImage_text_area().getUrl() != null){
                var url = document.createElement("Url");
                url.setTextContent(template_card.getImage_text_area().getUrl());
                imageTextArea.appendChild(url);
            }
            if(template_card.getImage_text_area().getAppid() != null){
                var appid = document.createElement("AppId");
                appid.setTextContent(template_card.getImage_text_area().getAppid());
                imageTextArea.appendChild(appid);
            }
            if(template_card.getImage_text_area().getPagepath() != null){
                var pagePath = document.createElement("PagePath");
                pagePath.setTextContent(template_card.getImage_text_area().getPagepath());
                imageTextArea.appendChild(pagePath);
            }
            if(template_card.getImage_text_area().getTitle() != null){
                var title = document.createElement("Title");
                title.setTextContent(template_card.getImage_text_area().getTitle());
                imageTextArea.appendChild(title);
            }
            if(template_card.getImage_text_area().getDesc() != null){
                var desc = document.createElement("Desc");
                desc.setTextContent(template_card.getImage_text_area().getDesc());
                imageTextArea.appendChild(desc);
            }
            if(template_card.getImage_text_area().getImage_url() != null){
                var imageUrl = document.createElement("ImageUrl");
                imageUrl.setTextContent(template_card.getImage_text_area().getImage_url());
                imageTextArea.appendChild(imageUrl);
            }
            templateCard.appendChild(imageTextArea);
        }
        document.appendChild(templateCard);
        return documentToString(document);
    }
}
