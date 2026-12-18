package com.openloom.core.domain.msg.workwechat.sso;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class SsoResult extends BaseResult {
    public String UserId;
    public String DeviceId;
}
