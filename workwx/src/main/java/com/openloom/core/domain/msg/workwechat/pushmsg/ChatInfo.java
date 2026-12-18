package com.openloom.core.domain.msg.workwechat.pushmsg;

import lombok.Data;

import java.util.List;

@Data
public class ChatInfo {
    private String chatid;
    private String name;
    private String owner;
    private List<String> userlist;
}
