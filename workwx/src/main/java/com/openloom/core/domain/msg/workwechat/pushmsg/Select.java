package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 下拉式的选择器
 */
@Data
public class Select {
    // 下拉式的选择器题目的key，用户提交选项后，会产生回调事件，回调事件会带上该key值表示该题，最长支持1024字节，不可重复
    private String question_key;
    // 下拉式的选择器上面的title
    private String title;
    // 默认选定的id，不填或错填默认第一个
    private String selected_id;
    // 下拉式的选择器选项列表
    private List<Option> option_list;
}
