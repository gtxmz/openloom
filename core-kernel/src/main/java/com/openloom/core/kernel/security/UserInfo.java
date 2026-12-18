package com.openloom.core.kernel.security;

import lombok.Data;

import java.util.List;

@Data
public class UserInfo {
    private Long userId;
    private String userName;
    private String name;
    private Long compId;
    private Long avatar;//头像对应的文件ID
    private boolean superAdmin;//是否是整个系统的管理员
    private boolean compAdmin;//是否当前公司管理员
    //private String ip;
    private List<String> roles;
    private List<String> authBtnList;
    private List<String> tokens;
    /**
     * 权限快照（roles、authBtnList）计算时的全局权限版本号，与全局版本号不一致时表示权限已变更需要懒刷新，
     * 为null表示历史数据未记录版本号，同样需要懒刷新（管理员账号的快照不记录版本号，始终为null）
     */
    private String permVersion;
}
