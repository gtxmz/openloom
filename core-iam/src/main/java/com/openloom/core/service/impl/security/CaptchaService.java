package com.openloom.core.service.impl.security;

import cloud.tianai.captcha.application.ImageCaptchaApplication;
import cloud.tianai.captcha.application.TACBuilder;
import cloud.tianai.captcha.application.vo.ImageCaptchaVO;
import cloud.tianai.captcha.common.constant.CommonConstant;
import cloud.tianai.captcha.generator.impl.StandardSliderImageCaptchaGenerator;
import cloud.tianai.captcha.resource.common.model.dto.Resource;
import cloud.tianai.captcha.resource.common.model.dto.ResourceMap;
import cloud.tianai.captcha.validator.common.model.dto.ImageCaptchaTrack;
import cloud.tianai.captcha.validator.impl.BasicCaptchaTrackValidator;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.security.CaptchaGenVO;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.security.ICaptchaService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.IpUtils;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.openloom.core.service.impl.cache.OpenloomCacheStore;

/**
 * 行为验证码服务实现，基于 tianai-captcha 核心库。
 * <p>
 * 生成/校验委托给首次使用时装配的 {@link ImageCaptchaApplication}（装配逻辑见 {@link #captchaApplication()}，内置模板之外叠加自绘模板与自备背景图随机选用）；
 * 校验通过后发放一次性凭证（captchaToken），存于缓存并设置有效期，登录接口以「取值即删」方式原子消费，防重放。
 */
@Component
@XSlf4j
public class CaptchaService implements ICaptchaService {
    /**
     * 一次性凭证默认有效期（秒），未配置时使用；缩短有效期以压缩凭证泄露后的可用窗口
     */
    private static final int DEFAULT_TOKEN_EXPIRE = 120;
    /**
     * 同一IP每分钟最多发证次数
     */
    private static final int GEN_LIMIT_PER_MINUTE = 30;
    /**
     * 发证限流窗口（秒）
     */
    private static final int GEN_LIMIT_WINDOW_SECONDS = 60;
    /**
     * 自备背景图在classpath下的路径（打包进openloom-core资源目录），滑块验证码底图；包级可见供测试清单对账
     */
    static final String[] BACKGROUNDS = {
            "captcha/backgrounds/bg-1.jpg",
            "captcha/backgrounds/bg-2.jpg",
            "captcha/backgrounds/bg-3.jpg",
            "captcha/backgrounds/bg-4.jpg",
            "captcha/backgrounds/bg-5.jpg",
            "captcha/backgrounds/bg-6.jpg",
            "captcha/backgrounds/bg-7.jpg",
            "captcha/backgrounds/bg-8.jpg",
            "captcha/backgrounds/bg-9.jpg",
            "captcha/backgrounds/bg-10.jpg",
            "captcha/backgrounds/bg-11.jpg",
            "captcha/backgrounds/bg-12.jpg",
            "captcha/backgrounds/bg-13.jpg",
            "captcha/backgrounds/bg-14.jpg",
            "captcha/backgrounds/bg-15.jpg",
            "captcha/backgrounds/bg-16.jpg",
            "captcha/backgrounds/bg-17.jpg",
            "captcha/backgrounds/bg-18.jpg",
            "captcha/backgrounds/bg-19.jpg",
            "captcha/backgrounds/bg-20.jpg",
    };

    /**
     * 自绘滑块模板目录（captcha/templates/ 下的子目录名，每目录一份 active.png/fixed.png 形状对），
     * 与内置模板共同进入生成随机池；包级可见供测试清单对账
     */
    static final String[] SLIDER_TEMPLATES = {
            "circle",
            "ellipse",
            "rounded-diamond",
            "rounded-triangle",
            "hexagon",
            "star",
            "heart",
            "clover",
    };

    /**
     * 验证码应用实例：首次生成/校验时由本类自行装配（非容器注入）
     */
    private volatile ImageCaptchaApplication imageCaptchaApplication;
    @Inject
    private ICacheService cacheService;
    @Inject
    private IConfigService configService;

    /**
     * 获取验证码应用单例：内置滑块模板 + 自绘滑块模板 + 项目自备背景图 +
     * {@link OpenloomCacheStore}（桥接ICacheService，Redis模式下状态跨节点共享）+
     * {@link BasicCaptchaTrackValidator}（滑块位置+轨迹行为校验，容错率走配置）。
     * <p>
     * 首次生成/校验时装配（懒加载），避免约35ms装配成本进入启动关键路径；
     * 装配放这里而不用 @Configuration/@Bean：Solon 两阶段加载下配置类的 @Bean 先于普通服务构建，
     * 依赖配置/缓存服务必然为 null。
     *
     * @return 验证码应用实例
     */
    private ImageCaptchaApplication captchaApplication() {
        var instance = imageCaptchaApplication;
        if (instance != null) {
            return instance;
        }
        synchronized (this) {
            if (imageCaptchaApplication == null) {
                var tolerant = configService.getFloat(ConfigKey.CAPTCHA_TOLERANT);
                float tolerantVal = tolerant == null ? 0.05f : tolerant;
                var builder = TACBuilder.builder()
                        .addDefaultTemplate()
                        .setCacheStore(new OpenloomCacheStore(cacheService))
                        .setValidator(new BasicCaptchaTrackValidator(tolerantVal));
                registerBackgrounds(builder);
                registerSliderTemplates(builder);
                imageCaptchaApplication = builder.build();
                log.info("==> 行为验证码装配完成，滑块容错率={}，自绘模板{}套", tolerantVal, SLIDER_TEMPLATES.length);
            }
            return imageCaptchaApplication;
        }
    }

    /**
     * 注册全部自备背景图资源（装配与测试共用，避免清单漂移）
     *
     * @param builder 验证码应用构建器
     */
    static void registerBackgrounds(TACBuilder builder) {
        for (var bg : BACKGROUNDS) {
            // addResource首参才是验证码类型（SLIDER=滑块）
            builder.addResource("SLIDER", classpathResource(bg));
        }
    }

    /**
     * 注册全部自绘滑块模板（目录内 active/fixed 图片对；装配与测试共用，避免清单漂移）
     *
     * @param builder 验证码应用构建器
     */
    static void registerSliderTemplates(TACBuilder builder) {
        for (var name : SLIDER_TEMPLATES) {
            var dir = "captcha/templates/" + name;
            var template = new ResourceMap(CommonConstant.DEFAULT_TAG, 2);
            template.put(StandardSliderImageCaptchaGenerator.TEMPLATE_ACTIVE_IMAGE_NAME,
                    classpathResource(dir + "/active.png"));
            template.put(StandardSliderImageCaptchaGenerator.TEMPLATE_FIXED_IMAGE_NAME,
                    classpathResource(dir + "/fixed.png"));
            builder.addTemplate("SLIDER", template);
        }
    }

    /**
     * 构造classpath资源描述
     *
     * @param path classpath下的资源路径（不含前缀）
     * @return 资源描述对象
     */
    private static Resource classpathResource(String path) {
        var resource = new Resource();
        // type=classpath 是资源提供者选择器（非验证码类型），data为纯类路径（不含前缀）
        resource.setType("classpath");
        resource.setData(path);
        return resource;
    }

    /**
     * 验证码功能总开关是否开启（灰度）
     *
     * @return 开启返回true，未配置时默认关闭
     */
    @Override
    public boolean isEnabled() {
        var enabled = configService.getBoolean(ConfigKey.CAPTCHA_ENABLED);
        return enabled != null && enabled;
    }

    /**
     * 生成滑块验证码
     *
     * @return 验证码图片数据（含id，不含答案坐标）
     */
    @Override
    public CaptchaGenVO generate() {
        // 同一IP发证限流：防止打码平台批量刷题
        checkGenRateLimit();
        var resp = captchaApplication().generateCaptcha("SLIDER");
        ImageCaptchaVO vo = resp.getData();
        var result = new CaptchaGenVO();
        result.setId(vo.getId());
        result.setType(vo.getType());
        result.setBackgroundImage(vo.getBackgroundImage());
        result.setTemplateImage(vo.getTemplateImage());
        result.setBackgroundImageWidth(vo.getBackgroundImageWidth());
        result.setBackgroundImageHeight(vo.getBackgroundImageHeight());
        result.setTemplateImageWidth(vo.getTemplateImageWidth());
        result.setTemplateImageHeight(vo.getTemplateImageHeight());
        return result;
    }

    /**
     * 校验滑块轨迹，通过后发放一次性凭证
     *
     * @param id    验证码id
     * @param track 滑动轨迹
     * @return 一次性凭证token
     */
    @Override
    public String check(String id, ImageCaptchaTrack track) {
        if (StringUtils.isEmpty(id) || track == null) {
            throw new BusinessException("验证码参数不完整");
        }
        var resp = captchaApplication().matching(id, track);
        if (resp == null || !resp.isSuccess()) {
            // 库内失败文案中英混杂（如"基础校验失败"与"basic check fail"），统一为固定中文文案，对齐官方体验页
            throw new BusinessException(HttpStatus.CAPTCHA_FAIL, "验证失败，请重新尝试！");
        }
        // 校验通过，发放绑定来源的一次性凭证
        var token = UUID.randomUUID().toString().replace("-", "");
        cacheService.store(Constants.CAPTCHA_TOKEN_PRE_SYMBOLS + token, buildCredential(), getTokenExpire(), TimeUnit.SECONDS);
        return token;
    }

    /**
     * 原子消费一次性凭证（取值即删）
     * <p>凭证与发证时的IP、UA摘要比对，不一致直接返回false（凭证已被原子删除）；
     * 无请求上下文（单测/内部调用）时允许消费，因为与发证方是同进程调用者</p>
     *
     * @param token 凭证
     * @return 凭证有效返回true
     */
    @Override
    public boolean consumeToken(String token) {
        if (StringUtils.isEmpty(token)) {
            return false;
        }
        var cached = cacheService.getAndRemove(Constants.CAPTCHA_TOKEN_PRE_SYMBOLS + token);
        if (StringUtils.isEmpty(cached)) {
            return false;
        }
        CaptchaCredential credential;
        try {
            credential = JsonUtils.deserialize(cached, CaptchaCredential.class);
        } catch (Throwable e) {
            // 无法解析的凭证值一律按无效处理（凭证已原子删除，不存在重复消费）
            log.warn("==> 验证码凭证格式非法，已丢弃");
            return false;
        }
        if (credential == null) {
            return false;
        }
        var ctx = ContextUtils.getContext();
        if (ctx == null) {
            // 无请求上下文：发证时同样按空来源绑定，允许同一进程内的调用方消费
            return true;
        }
        return Objects.equals(credential.getIpHash(), HashUtils.md5(IpUtils.getIp(ctx)))
                && Objects.equals(credential.getUaHash(), HashUtils.md5(ctx.userAgent()));
    }

    /**
     * 构造凭证的来源绑定信息（发证时的IP与UA摘要）；无请求上下文时按空来源绑定
     *
     * @return 凭证缓存值
     */
    private static CaptchaCredential buildCredential() {
        var credential = new CaptchaCredential();
        var ctx = ContextUtils.getContext();
        if (ctx == null) {
            // 无请求上下文（单测/内部调用）：保持可用，按空来源绑定，消费时同样无上下文即允许
            credential.setIpHash("");
            credential.setUaHash("");
            return credential;
        }
        credential.setIpHash(HashUtils.md5(IpUtils.getIp(ctx)));
        credential.setUaHash(HashUtils.md5(ctx.userAgent()));
        return credential;
    }

    /**
     * 同一IP发证限流（每分钟最多 {@link #GEN_LIMIT_PER_MINUTE} 次）；无请求上下文时跳过
     */
    private void checkGenRateLimit() {
        var ip = ContextUtils.getIp();
        if (StringUtils.isEmpty(ip)) {
            return;
        }
        var count = cacheService.increment(Constants.CAPTCHA_GEN_LIMIT_PRE_SYMBOLS + ip, 1, GEN_LIMIT_WINDOW_SECONDS);
        if (count > GEN_LIMIT_PER_MINUTE) {
            throw new BusinessException("验证码获取过于频繁，请稍后重试");
        }
    }

    /**
     * 一次性凭证的缓存值：绑定发证时的客户端IP与UA摘要（MD5），消费时比对来源
     */
    @Data
    @NoArgsConstructor
    public static class CaptchaCredential {
        /**
         * 发证时客户端IP的MD5
         */
        private String ipHash;
        /**
         * 发证时浏览器UA的MD5
         */
        private String uaHash;
    }

    /**
     * 获取一次性凭证有效期（秒），未配置时用默认值
     *
     * @return 有效期秒数
     */
    private int getTokenExpire() {
        var expire = configService.getInteger(ConfigKey.CAPTCHA_TOKEN_EXPIRE);
        return expire == null || expire <= 0 ? DEFAULT_TOKEN_EXPIRE : expire;
    }
}
