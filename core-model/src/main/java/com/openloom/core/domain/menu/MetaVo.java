package com.openloom.core.domain.menu;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

@Data
public class MetaVo {
    /**
     * 名称
     */
    @NotBlank(message = "菜单名称不能为空")
    private String title;
    private Long dynamicPageId;
    /**
     * 链接
     */
    private String url;
    /**
     * 帆软报表链接
     */
    private String reportUrl;
    /**
     * 是否隐藏
     */
    private Boolean isHide;
    /**
     * 是否缓存
     */
    private Boolean isKeepAlive;
    /**
     * 是否全屏显示
     */
    private Boolean isFull;
    /**
     * 是否固定
     */
    private Boolean isAffix;
    /**
     * 是否内嵌显示
     */
    private Boolean isIframe;
    /**
     * 图标
     */
    private String icon;
    /**
     * 是否显示用户信息水印
     */
    private Boolean showUserInfo;
}
