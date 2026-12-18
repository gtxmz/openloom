package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 文本通知型消息
 */
@Data
public class TemplateCardText {
    // 模板卡片类型
    private final CardType card_type = CardType.text_notice;
    // 卡片来源样式信息，不需要来源样式可不填写
    private Source source;
    // 卡片右上角更多操作按钮
    private ActionMenu action_menu;
    // 任务id，同一个应用任务id不能重复，只能由数字、字母和“_-@”组成，最长128字节，填了action_menu字段的话本字段必填
    // 当更新卡片时此字段应为null
    private String task_id;
    // 一级标题
    private MainTitle main_title;
    // 引用文献样式
    private QuoteArea quote_area;
    // 关键数据样式
    private EmphasisContent emphasis_content;
    // 二级普通文本，建议不超过160个字，（支持id转译）
    private String sub_title_text;
    // 二级标题+文本列表，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过6
    private List<HorizontalContent> horizontal_content_list;
    // 跳转指引样式的列表，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过3
    private List<Jump> jump_list;
    // 跳转事件类型，1 代表跳转url，2 代表打开小程序。text_notice卡片模版中该字段取值范围为[1,2]
    private CardAction card_action;
}
