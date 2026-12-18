package com.openloom.core.domain.security;

import lombok.Data;

/**
 * 行为验证码生成结果（返回给前端渲染滑块）。
 * <p>
 * 不含答案坐标，答案状态存于服务端缓存（{@code sys_auth:tac:}），前端仅拿到图片与尺寸。
 */
@Data
public class CaptchaGenVO {
    /**
     * 验证码id，校验时须原样回传
     */
    private String id;
    /**
     * 验证码类型（SLIDER=滑块）
     */
    private String type;
    /**
     * 背景图base64
     */
    private String backgroundImage;
    /**
     * 滑块模板图base64
     */
    private String templateImage;
    /**
     * 背景图宽度
     */
    private Integer backgroundImageWidth;
    /**
     * 背景图高度
     */
    private Integer backgroundImageHeight;
    /**
     * 滑块模板图宽度
     */
    private Integer templateImageWidth;
    /**
     * 滑块模板图高度
     */
    private Integer templateImageHeight;
}
