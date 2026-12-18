package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

/**
 * 卡片右上角更多操作按钮
 */
@Data
public class ActionMenu {
    // 更多操作界面的描述
    private String desc;
    // 操作列表，列表长度取值范围为 [1, 3]
    private List<TextKey> action_list;
}
