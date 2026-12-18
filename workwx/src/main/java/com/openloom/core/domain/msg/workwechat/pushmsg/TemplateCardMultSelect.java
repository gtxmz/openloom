package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 多项选择型
 */
@Data
public class TemplateCardMultSelect {
    // 模板卡片类型
    private final CardType card_type = CardType.multiple_interaction;
    // 卡片来源样式信息，不需要来源样式可不填写
    private Source source;
    // 一级标题
    private MainTitle main_title;
    // 任务id，同一个应用任务id不能重复，只能由数字、字母和“_-@”组成，最长128字节
    // 推送卡片消息时需要用到，更新卡片消息时此字段应为null
    private String task_id;
    // 提交按钮样式
    private SubmitButton submit_button;
    // 下拉式的选择器列表，multiple_interaction类型的卡片该字段不可为空，一个消息最多支持 3 个选择器
    private List<Select> select_list;
    // 按钮替换文案，填写本字段后会展现灰色不可点击按钮
    // 仅更新卡片时需要用到，推送卡片消息时此字段应为null
    private String replace_text;
}
