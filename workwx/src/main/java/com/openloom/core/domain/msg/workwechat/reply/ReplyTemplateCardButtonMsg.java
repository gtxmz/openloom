package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.msg.workwechat.pushmsg.TemplateCardButton;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复更新按钮交互型卡片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyTemplateCardButtonMsg extends ReplyMsg {
    private TemplateCardButton template_card;

    @Override
    public String toXmlString() {
        if (template_card == null) {
            throw new ArgumentException("template_card 不能为空");
        }
        if (msgType != ReplyMsgType.update_template_card) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyTemplateCardButtonMsg");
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
        if (template_card.getSub_title_text() != null) {
            var subTitleText = document.createElement("SubTitleText");
            subTitleText.setTextContent(template_card.getSub_title_text());
            templateCard.appendChild(subTitleText);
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
        if (ListUtils.isNotEmpty(template_card.getButton_list())) {
            for (var button : template_card.getButton_list()) {
                var buttonList = document.createElement("ButtonList");
                if (button.getText() != null) {
                    var text = document.createElement("Text");
                    text.setTextContent(button.getText());
                    buttonList.appendChild(text);
                }
                if (button.getKey() != null) {
                    var key = document.createElement("Key");
                    key.setTextContent(button.getKey());
                    buttonList.appendChild(key);
                }
                if (button.getStyle() != null) {
                    var style = document.createElement("Style");
                    style.setTextContent(button.getStyle().toString());
                    buttonList.appendChild(style);
                }
                templateCard.appendChild(buttonList);
            }
        }
        if (template_card.getReplaceText() != null) {
            var replaceText = document.createElement("ReplaceText");
            replaceText.setTextContent(template_card.getReplaceText());
            templateCard.appendChild(replaceText);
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
        if (template_card.getButton_selection() != null) {
            var buttonSelection = document.createElement("ButtonSelection");
            if (template_card.getButton_selection().getTitle() != null) {
                var title = document.createElement("Title");
                title.setTextContent(template_card.getButton_selection().getTitle());
                buttonSelection.appendChild(title);
            }
            if (template_card.getButton_selection().getQuestion_key() != null) {
                var questionKey = document.createElement("QuestionKey");
                questionKey.setTextContent(template_card.getButton_selection().getQuestion_key());
                buttonSelection.appendChild(questionKey);
            }
            if (template_card.getButton_selection().getSelected_id() != null) {
                var selectedId = document.createElement("SelectedId");
                selectedId.setTextContent(template_card.getButton_selection().getSelected_id());
                buttonSelection.appendChild(selectedId);
            }
            if (template_card.getButton_selection().getDisabled() != null) {
                var disabled = document.createElement("Disabled");
                disabled.setTextContent(template_card.getButton_selection().getDisabled().toString());
                buttonSelection.appendChild(disabled);
            }
            if (ListUtils.isNotEmpty(template_card.getButton_selection().getOption_list())) {
                for (var option : template_card.getButton_selection().getOption_list()) {
                    var optionList = document.createElement("OptionList");
                    if (option.getId() != null) {
                        var id = document.createElement("Id");
                        id.setTextContent(option.getId());
                        optionList.appendChild(id);
                    }
                    if (option.getText() != null) {
                        var text = document.createElement("Text");
                        text.setTextContent(option.getText());
                        optionList.appendChild(text);
                    }
                    buttonSelection.appendChild(optionList);
                }
            }
            templateCard.appendChild(buttonSelection);
        }
        document.appendChild(templateCard);
        return documentToString(document);
    }
}
