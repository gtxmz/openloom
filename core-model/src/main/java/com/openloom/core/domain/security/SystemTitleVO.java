package com.openloom.core.domain.security;

import lombok.Data;

/**
 * 系统标题信息（登录页与主界面左上角展示用）。
 * <p>
 * companyName 仅在参数配置开启显示公司/租户名称且能解析到公司/租户时有值，为空表示不展示。
 */
@Data
public class SystemTitleVO {
    /**
     * 系统名称
     */
    private String title;
    /**
     * 公司/租户名称
     */
    private String companyName;
    /**
     * 当前租户是否启用免密登录（免密登录地址与用户查询接口均已配置），登录页据此决定是否展示免密登录按钮
     */
    private Boolean adSsoEnabled;
}
