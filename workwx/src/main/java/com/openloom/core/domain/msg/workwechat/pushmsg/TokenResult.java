package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class TokenResult extends BaseResult {
    private String access_token;
    private Integer expires_in;
}