package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 图文展示型消息
 */
@Data
public class TemplateCardImage {
    // 模板卡片类型
    private final CardType card_type = CardType.news_notice;
    // 卡片来源样式信息，不需要来源样式可不填写
    private Source source;
    // 卡片右上角更多操作按钮
    private ActionMenu action_menu;
    // 任务id，同一个应用任务id不能重复，只能由数字、字母和“_-@”组成，最长128字节，填了action_menu字段的话本字段必填
    // 更新卡片内容时此字段应为null
    private String task_id;
    // 一级标题
    private MainTitle main_title;
    // 引用文献样式
    private QuoteArea quote_area;
    // 左图右文样式，news_notice类型的卡片，card_image和image_text_area两者必填一个字段，不可都不填
    private ImageTextArea image_text_area;
    // 图片样式，news_notice类型的卡片，card_image和image_text_area两者必填一个字段，不可都不填
    private CardImage card_image;
    // 卡片二级垂直内容，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过4
    private List<VerticalContent> vertical_content_list;
    // 二级标题+文本列表，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过6
    private List<HorizontalContent> horizontal_content_list;
    // 跳转指引样式的列表，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过3
    private List<Jump> jump_list;
    // 跳转事件类型，1 代表跳转url，2 代表打开小程序。text_notice卡片模版中该字段取值范围为[1,2]
    private CardAction card_action;
}
