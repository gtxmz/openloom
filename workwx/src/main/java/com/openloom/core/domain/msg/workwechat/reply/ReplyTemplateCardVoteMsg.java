package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.msg.workwechat.pushmsg.TemplateCardVote;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复更新投屏选择型卡片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyTemplateCardVoteMsg extends ReplyMsg {
    private TemplateCardVote template_card;

    @Override
    public String toXmlString() {
        if (template_card == null) {
            throw new ArgumentException("template_card 不能为空");
        }
        if (msgType != ReplyMsgType.update_template_card) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyTemplateCardVoteMsg");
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
        if(template_card.getCheckbox() != null){
            var checkbox = document.createElement("CheckBox");
            if(template_card.getCheckbox().getQuestion_key() != null){
                var questionKey = document.createElement("QuestionKey");
                questionKey.setTextContent(template_card.getCheckbox().getQuestion_key());
                checkbox.appendChild(questionKey);
            }
            if(template_card.getCheckbox().getMode() != null){
                var mode = document.createElement("Mode");
                mode.setTextContent(template_card.getCheckbox().getMode().toString());
                checkbox.appendChild(mode);
            }
            if(template_card.getCheckbox().getDisabled() != null){
                var disabled = document.createElement("Disabled");
                disabled.setTextContent(template_card.getCheckbox().getDisabled().toString());
                checkbox.appendChild(disabled);
            }
            if(ListUtils.isNotEmpty(template_card.getCheckbox().getOption_list())){
                for(var option : template_card.getCheckbox().getOption_list()) {
                    var optionList = document.createElement("OptionList");
                    if(option.getId() != null){
                        var id = document.createElement("Id");
                        id.setTextContent(option.getId());
                        optionList.appendChild(id);
                    }
                    if(option.getText() != null){
                        var text = document.createElement("Text");
                        text.setTextContent(option.getText());
                        optionList.appendChild(text);
                    }
                    if(option.getIs_checked() != null){
                        var isChecked = document.createElement("IsChecked");
                        isChecked.setTextContent(option.getIs_checked().toString());
                        optionList.appendChild(isChecked);
                    }
                    checkbox.appendChild(optionList);
                }
            }
            templateCard.appendChild(checkbox);
        }
        if(template_card.getSubmit_button() != null){
            var submitButton = document.createElement("SubmitButton");
            if(template_card.getSubmit_button().getText() != null){
                var text = document.createElement("Text");
                text.setTextContent(template_card.getSubmit_button().getText());
                submitButton.appendChild(text);
            }
            if(template_card.getSubmit_button().getKey() != null){
                var key = document.createElement("Key");
                key.setTextContent(template_card.getSubmit_button().getKey());
                submitButton.appendChild(key);
            }
            templateCard.appendChild(submitButton);
        }
        document.appendChild(templateCard);
        return documentToString(document);
    }
}
