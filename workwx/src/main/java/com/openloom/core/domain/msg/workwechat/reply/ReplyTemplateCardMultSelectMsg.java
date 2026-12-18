package com.openloom.core.domain.msg.workwechat.reply;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.msg.workwechat.pushmsg.TemplateCardMultSelect;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 回复更新多项选择型卡片消息
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReplyTemplateCardMultSelectMsg extends ReplyMsg {
    private TemplateCardMultSelect template_card;

    @Override
    public String toXmlString() {
        if (template_card == null) {
            throw new ArgumentException("template_card 不能为空");
        }
        if (msgType != ReplyMsgType.update_template_card) {
            throw new ArgumentException("消息类型与对象不匹配，消息类型：" + msgType.name() + "，对象类型：ReplyTemplateCardMultSelectMsg");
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
        if (ListUtils.isNotEmpty(template_card.getSelect_list())) {
            for(var select : template_card.getSelect_list()) {
                var selectList = document.createElement("SelectList");
                if(select.getQuestion_key() != null){
                    var questionKey = document.createElement("QuestionKey");
                    questionKey.setTextContent(select.getQuestion_key());
                    selectList.appendChild(questionKey);
                }
                if(select.getTitle() != null){
                    var title = document.createElement("Title");
                    title.setTextContent(select.getTitle());
                    selectList.appendChild(title);
                }
                if(select.getSelected_id() != null){
                    var selectedId = document.createElement("SelectedId");
                    selectedId.setTextContent(select.getSelected_id());
                    selectList.appendChild(selectedId);
                }
                if(ListUtils.isNotEmpty(select.getOption_list())){
                    for(var option : select.getOption_list()){
                        var optionList = document.createElement("OptionList");
                        if(option.getId() != null){
                            var id = document.createElement("Id");
                            id.setTextContent(option.getId());
                            optionList.appendChild(id);
                        }
                        if(option.getText() != null){
                            var text = document.createElement("Text");
                            text.setTextContent(option.getText());
                        }
                        selectList.appendChild(optionList);
                    }
                }
                templateCard.appendChild(selectList);
            }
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
