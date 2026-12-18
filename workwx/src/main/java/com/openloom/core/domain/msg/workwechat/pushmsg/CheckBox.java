package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 选择题样式
 */
@Data
public class CheckBox {
    // 选择题key值，用户提交选项后，会产生回调事件，回调事件会带上该key值表示该题，最长支持1024字节
    private String question_key;
    // 选择题模式，单选：0，多选：1，不填默认0
    private Integer mode;
    // 是否可以选择状态，更新时可用
    private Boolean disabled;
    // 选项list，选项个数不超过 20 个，最少1个
    private List<CheckBoxOption> option_list;
}
