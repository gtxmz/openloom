package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 投票选择型
 */
@Data
public class TemplateCardVote {
    // 模板卡片类型
    private final CardType card_type = CardType.vote_interaction;
    // 卡片来源样式信息，不需要来源样式可不填写
    private Source source;
    // 一级标题
    private MainTitle main_title;
    // 任务id，同一个应用任务id不能重复，只能由数字、字母和“_-@”组成，最长128字节
    // 更新卡片时此处应为null
    private String task_id;
    // 选择题样式
    private CheckBox checkbox;
    // 提交按钮样式
    private SubmitButton submit_button;
}
