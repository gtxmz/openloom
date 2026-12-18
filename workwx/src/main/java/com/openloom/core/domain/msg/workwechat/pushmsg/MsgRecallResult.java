package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 撤回消息后返回的内容
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class MsgRecallResult extends BaseResult {
    private String errmsg;
}
