package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

/**
 * 选项
 */
@Data
public class CheckBoxOption {
    // 选项id，用户提交选项后，会产生回调事件，回调事件会带上该id值表示该选项，最长支持128字节，不可重复
    private String id;
    // 选项文案描述，建议不超过17个字
    private String text;
    // 该选项是否要默认选中
    private Boolean is_checked;
}
