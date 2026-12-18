package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 更新消息后返回的数据
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class MsgUpdateResult extends BaseResult {
    // 如果部分指定的用户无权限或不存在，更新仍然执行，但会返回无效的部分（即invalid_userids），常见的原因是用户不在应用的可见范围内或者不在消息的接收范围内。
    private List<String> invalid_userids;
    private List<Integer> invalid_partyids;
    private List<Integer> invalid_tagids;
}
