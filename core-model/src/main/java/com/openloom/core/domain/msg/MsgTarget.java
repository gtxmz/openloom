package com.openloom.core.domain.msg;

import java.util.List;

/**
 * 消息接收者（厂商无关）。
 * <p>账号标识由各厂商实现按自身账号体系解释：企业微信为 userId、钉钉为 userId、飞书为 open_id 等；
 * 部门与标签为厂商侧 id。企微应用名等厂商私有维度不进本类型。</p>
 *
 * @param accounts    接收账号，null 视为空集合
 * @param departments 接收部门 id，null 视为空集合
 * @param tags        接收标签 id，null 视为空集合
 * @param toAll       是否发送给应用可见范围内的全部成员
 */
public record MsgTarget(List<String> accounts, List<String> departments, List<String> tags, boolean toAll) {
    public MsgTarget {
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
        departments = departments == null ? List.of() : List.copyOf(departments);
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    /**
     * 按账号投递
     *
     * @param accounts 接收账号
     * @return 接收者
     */
    public static MsgTarget users(List<String> accounts) {
        return new MsgTarget(accounts, null, null, false);
    }

    /**
     * 按账号投递
     *
     * @param accounts 接收账号
     * @return 接收者
     */
    public static MsgTarget users(String... accounts) {
        return users(List.of(accounts));
    }

    /**
     * 投递给应用可见范围内的全部成员
     *
     * @return 接收者
     */
    public static MsgTarget all() {
        return new MsgTarget(null, null, null, true);
    }

    /**
     * 是否没有任何投递目标
     *
     * @return true=账号、部门、标签均为空且非全员
     */
    public boolean isEmpty() {
        return !toAll && accounts.isEmpty() && departments.isEmpty() && tags.isEmpty();
    }
}
