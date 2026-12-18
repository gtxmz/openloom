package com.openloom.common.domain;

/**
 * 实体事件策略类型
 */
public enum EventEntityStrategy {
    ALL,//会依次调用所有订阅方，将结果依次存入results中，若有异常则抛出最后一次的异常
    SINGLE,//随机调用一个订阅方，会将订阅方的异常抛出
    FIRST,//调用第一个订阅方，会将订阅方的异常抛出
    LAST,//调用最后一个订阅方，会将订阅方的异常抛出
}
