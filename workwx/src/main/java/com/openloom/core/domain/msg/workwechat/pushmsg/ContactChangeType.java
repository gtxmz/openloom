package com.openloom.core.domain.msg.workwechat.pushmsg;

/**
 * 通讯录变更事件类型
 */
public enum ContactChangeType {
    create_user,
    update_user,
    delete_user,
    create_party,
    update_party,
    delete_party,
    create_tag,
    update_tag,
    delete_tag,
}
