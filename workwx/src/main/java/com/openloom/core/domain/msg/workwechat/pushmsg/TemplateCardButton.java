package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 按钮交互型消息
 */
@Data
public class TemplateCardButton {
    // 模板卡片类型
    private final CardType card_type = CardType.button_interaction;
    // 卡片来源样式信息，不需要来源样式可不填写
    private Source source;
    // 卡片右上角更多操作按钮
    private ActionMenu action_menu;
    // 一级标题
    private MainTitle main_title;
    // 引用文献样式
    private QuoteArea quote_area;
    // 二级普通文本，建议不超过160个字，（支持id转译）
    private String sub_title_text;
    // 二级标题+文本列表，该字段可为空数组，但有数据的话需确认对应字段是否必填，列表长度不超过6
    private List<HorizontalContent> horizontal_content_list;
    // 跳转事件类型，1 代表跳转url，2 代表打开小程序。text_notice卡片模版中该字段取值范围为[1,2]
    private CardAction card_action;
    // 任务id，同一个应用任务id不能重复，只能由数字、字母和“_-@”组成，最长128字节
    // 更新卡片时此处应为null
    private String task_id;
    // 下拉式的选择器
    private ButtonSelection button_selection;
    // 按钮列表，列表长度不超过6
    private List<Button> button_list;
    //按钮替换文案，填写本字段后会展现灰色不可点击按钮，仅更新时需要用到该字段
    private String replaceText;
}
