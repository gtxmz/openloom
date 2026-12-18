package com.openloom.core.domain.user;

import com.openloom.core.kernel.security.UserInfo;

import java.util.ArrayList;

public interface UserEntity {
    Long getId();

    void setId(Long id);

    String getAccount();

    void setAccount(String account);

    String getName();

    void setName(String name);

    String getPassword();

    void setPassword(String password);

    Long getAvatar();

    void setAvatar(Long avatar);

    String getSalt();

    void setSalt(String salt);

    String getTotpSecret();

    void setTotpSecret(String totpSecret);

    Boolean getTotpLoginEnabled();

    void setTotpLoginEnabled(Boolean totpLoginEnabled);

    Boolean getCompAdmin();

    void setCompAdmin(Boolean admin);

    Boolean getSuperAdmin();

    void setSuperAdmin(Boolean superAdmin);

    Long getCompId();

    void setCompId(Long compId);

    Boolean getAdUser();

    void setAdUser(Boolean adUser);

    Boolean getMustChangePwd();

    void setMustChangePwd(Boolean mustChangePwd);

    default UserInfo toUserInfo() {
        var userInfo = new UserInfo();
        userInfo.setUserId(getId());
        userInfo.setUserName(getAccount());
        userInfo.setName(getName());
        userInfo.setAvatar(getAvatar());
        userInfo.setCompId(getCompId());
        userInfo.setSuperAdmin(getSuperAdmin());
        userInfo.setCompAdmin(getCompAdmin());
        userInfo.setTokens(new ArrayList<>());
        return userInfo;
    }
}
