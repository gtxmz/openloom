package com.openloom.core.domain.user;

import lombok.Data;

import java.util.List;

@Data
public class UserPermInfo {
    private String userName;
    private String photo;
    private List<String> roles;
    private List<String> authBtnList;
}
