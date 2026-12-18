package com.openloom.common.domain;

import cn.hutool.core.util.IdUtil;
import lombok.Getter;

import java.nio.charset.StandardCharsets;

@Getter
public class Event {
    //消息主题
    private final String topic;
    //消息内容
    private final byte[] content;
    //是否广播，即所有订阅者都能收到
    private boolean broadcast = false;
    //消息的延时，单位：秒
    private int delay = 0;
    //0表示发完后，服务端不需要确认，消费者端有没有收到，也不管了，默认是1，需要确认，未确认会重发
    //仅集群部署时有效，单机部署不存在收不到的问题
    private int qos = 1;
    private int times = 0;
    private final String id = IdUtil.randomUUID();
    public Event(String topic, byte[] content) {
        this.topic = topic;
        this.content = content;
    }

    public Event(String topic, String content) {
        this.topic = topic;
        this.content = content == null ? null : content.getBytes(StandardCharsets.UTF_8);
    }

    public Event broadcast(boolean broadcast) {
        this.broadcast = broadcast;
        return this;
    }

    public Event delay(int delay) {
        this.delay = delay;
        return this;
    }

    public Event qos(int qos) {
        this.qos = qos;
        return this;
    }

    public void addTime() {
        times++;
    }
    public String getContentAsString() {
        return content == null ? null : new String(content, StandardCharsets.UTF_8);
    }
}
