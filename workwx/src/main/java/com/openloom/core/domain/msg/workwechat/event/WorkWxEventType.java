package com.openloom.core.domain.msg.workwechat.event;

/**
 * 企业微信推送的事件类型
 */
public enum WorkWxEventType {
    userMsg,//用户主动发送消息给应用
    //关注与取消关注触发时机:
    //成员已经加入企业，管理员添加成员到应用可见范围(或移除可见范围)时
    //成员已经在应用可见范围，成员加入(或退出)企业时
    subscribe,//关注
    unsubscribe,//取消关注
    enter_agent,//进入应用
    LOCATION,//上报地理位置
    batch_job_result,//异步任务完成事件（通讯录中）
    change_contact,//通讯录变更事件（成员与部门的新增、修改、删除以及标签成员变更）
    click,//点击菜单拉取消息
    view,//点击菜单跳转链接
    scancode_push,//扫码推事件
    scancode_waitmsg,//扫码推事件且弹出“消息接收中”提示框
    pic_sysphoto,//弹出系统拍照发图
    pic_photo_or_album,//弹出拍照或者相册发图
    pic_weixin,//弹出微信相册发图器
    location_select,//弹出地理位置选择器
    //审批状态通知事件，触发时机：
    //1. 自建/第三方应用调用审批流程引擎发起申请之后，审批状态发生变化时
    //2. 自建/第三方应用调用审批流程引擎发起申请之后，在“审批中”状态，有任意审批人进行审批操作时
    open_approval_change,
    //企业互联共享应用事件回调，触发时机：
    //1. 上级企业把自建应用共享给下级企业使用
    //2. 上级企业把下级企业从共享应用中移除
    share_agent_change,
    //上下游共享应用事件回调，触发时机：
    //1. 上游企业把自建应用共享给下游企业使用
    //2. 上游企业把下游企业从共享应用中移除
    share_chain_change,
    template_card_event,//模板卡片事件推送
    close_inactive_agent,//长期未使用应用临时停用事件
    reopen_inactive_agent,//长期未使用应用重新启用事件
}
