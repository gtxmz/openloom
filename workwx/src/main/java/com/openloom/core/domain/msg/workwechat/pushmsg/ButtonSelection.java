package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 下拉式的选择器
 */
@Data
public class ButtonSelection {
    // 下拉式的选择器的key，用户提交选项后，会产生回调事件，回调事件会带上该key值表示该题，最长支持1024字节
    private String question_key;
    // 下拉式的选择器左边的标题
    private String title;
    // 选项列表，下拉选项不超过 10 个，最少1个
    private List<Option> option_list;
    // 默认选定的id，不填或错填默认第一个
    private String selected_id;
    // 是否可以选择状态，更新卡片时需要用到
    private Boolean disabled;
}
