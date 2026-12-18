package com.openloom.core.domain.msg.workwechat;

import lombok.Data;

@Data
public class BaseResult {
    private Integer errcode;
    private String errmsg;
}
