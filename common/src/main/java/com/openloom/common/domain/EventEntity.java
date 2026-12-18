package com.openloom.common.domain;

import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

/**
 * 实体事件，用于预埋锚点，供后续业务介入，有返回值
 */
@Getter
public abstract class EventEntity<T> {
    //各个调用方的返回结果集合，results的个数代表了订阅方的个数
    protected final List<T> results = new ArrayList<>();
}
