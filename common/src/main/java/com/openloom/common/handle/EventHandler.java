package com.openloom.common.handle;

import com.openloom.common.domain.Event;

/**
 * 事件监听器
 */
public interface EventHandler {
    /**
     * 若由于网络等其他问题未能确认消息，该消息会进入重试队列（qos为0的消息除外），后续会重新调用onEvent
     * 若onEvent中的代码重复执行会有逻辑问题，请根据event的id是否重复或者根据times是否大于0判断是否重发的事件然后针对性处理
     */
    void onEvent(Event event);
}
