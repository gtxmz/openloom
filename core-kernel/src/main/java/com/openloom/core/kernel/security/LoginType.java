package com.openloom.core.kernel.security;

import lombok.Getter;

/**
 * 登录类型
 * pc：电脑登录，生成的token绑定ip，盗用token无效
 * mobile：移动端登录，不绑定ip（主要是ip会变动），移动端相对私密并且访问的地址都是https，一般不会被盗用token
 * simulateLogin：模拟登录，模拟登录情况下无法新增、更新、删除数据
 * api：一般用于提供给第三方调用本系统接口
 */
@Getter
public enum LoginType {
    PC("电脑"),
    MOBILE("移动端"),
    SIMULATE("模拟登录"),
    API("外部API调用"),
    RESTRICTED("受限待办");
    private final String name;
    LoginType(String name) {
        this.name = name;
    }
}
