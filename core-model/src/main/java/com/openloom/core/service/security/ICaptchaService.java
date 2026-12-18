package com.openloom.core.service.security;

import cloud.tianai.captcha.validator.common.model.dto.ImageCaptchaTrack;
import com.openloom.core.domain.security.CaptchaGenVO;

/**
 * 行为验证码服务：生成滑块、校验轨迹、发放并消费一次性凭证。
 */
public interface ICaptchaService {
    /**
     * 验证码功能总开关是否开启（灰度）。关闭时验证码闸门整体旁路。
     *
     * @return 开启返回true
     */
    boolean isEnabled();

    /**
     * 生成滑块验证码
     *
     * @return 验证码图片数据（含id，不含答案坐标）
     */
    CaptchaGenVO generate();

    /**
     * 校验滑块轨迹，通过后发放一次性凭证（captchaToken）
     *
     * @param id    验证码id
     * @param track 滑动轨迹
     * @return 一次性凭证token，供登录接口携带消费
     */
    String check(String id, ImageCaptchaTrack track);

    /**
     * 原子消费一次性凭证（取值即删），用于登录闸门校验；凭证绑定发证时的IP与UA摘要，来源不一致视为无效
     *
     * @param token 凭证
     * @return 凭证有效返回true
     */
    boolean consumeToken(String token);
}
