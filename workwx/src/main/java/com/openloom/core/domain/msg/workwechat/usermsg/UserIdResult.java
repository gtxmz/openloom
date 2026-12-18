package com.openloom.core.domain.msg.workwechat.usermsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class UserIdResult extends BaseResult {
    private String userid;//成员UserID
    private String openid;//非企业成员的标识，对当前企业唯一
}
