package com.openloom.core.domain.msg.workwechat.pushmsg;

import com.openloom.core.domain.msg.workwechat.BaseResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public class UploadImageResult extends BaseResult {
    private String url;
}
