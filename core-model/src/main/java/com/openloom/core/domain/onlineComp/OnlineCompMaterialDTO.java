package com.openloom.core.domain.onlineComp;

import lombok.Data;

/**
 * 在线组件物料元数据（供页面设计器注册物料，不含产物）
 *
 */
@Data
public class OnlineCompMaterialDTO {
    /**
     * 组件编码
     */
    private String code;
    /**
     * 组件名称
     */
    private String name;
    /**
     * 组件图标
     */
    private String icon;
    /**
     * 物料分组名称
     */
    private String groupName;
    /**
     * 组件说明
     */
    private String description;
    /**
     * 组件元数据 JSON
     */
    private String meta;
    /**
     * 当前发布版本号
     */
    private Integer version;
    /**
     * 派生适用平台：pc / mobile / all（设计器物料按平台过滤）
     */
    private String platform;
}
