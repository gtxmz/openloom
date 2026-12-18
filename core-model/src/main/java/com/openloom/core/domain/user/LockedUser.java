package com.openloom.core.domain.user;

import lombok.Data;

@Data
public class LockedUser {
    private String account;
    private String userName;
    private String ip;
    private Integer ttl;
    /**
     * 锁定类型（双轨锁定区分展示与解锁），账号级锁定时ip为空
     */
    private LockType lockType;
}
