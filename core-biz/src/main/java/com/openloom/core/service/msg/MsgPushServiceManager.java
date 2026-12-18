package com.openloom.core.service.msg;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.service.config.IConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.AppContext;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 消息推送服务路由。
 * <p>启动期收集容器内全部 {@link IMsgPushService} 实现，按实现声明的厂商标识路由；
 * 标识为空或重复注册直接阻断启动。标识与配置值统一去空白、转小写后再比对，
 * 新增厂商只需新增实现并声明标识，无需改动框架。</p>
 */
@Component
@XSlf4j
public class MsgPushServiceManager {
    /**
     * 配置读取（默认厂商）
     */
    @Inject
    protected IConfigService configService;
    /**
     * 厂商标识 → 推送实现
     */
    private final Map<String, IMsgPushService> services = new LinkedHashMap<>();

    /**
     * 启动期收集全部推送实现（bean 扫描完成后执行）
     */
    @Init
    public void init() {
        collect(Solon.context());
    }

    /**
     * 收集指定容器内的全部推送实现
     *
     * @param context 应用上下文
     */
    public synchronized void collect(AppContext context) {
        collect(context.getBeansOfType(IMsgPushService.class));
    }

    /**
     * 收集全部推送实现（供启动期与单测直接调用）
     *
     * @param list 推送实现清单
     */
    public synchronized void collect(Collection<IMsgPushService> list) {
        Map<String, IMsgPushService> collected = new LinkedHashMap<>();
        for (IMsgPushService service : list) {
            String provider = normalize(service.provider());
            if (provider == null) {
                throw new BusinessException("消息推送实现未声明厂商标识: " + service.getClass().getName());
            }
            IMsgPushService existing = collected.putIfAbsent(provider, service);
            if (existing != null) {
                throw new BusinessException("消息推送厂商[" + provider + "]重复注册: "
                        + existing.getClass().getName() + " 与 " + service.getClass().getName());
            }
        }
        services.clear();
        services.putAll(collected);
        log.info("消息推送实现注册完成：{}", services.keySet());
    }

    /**
     * 按厂商标识取推送实现，标识忽略大小写与首尾空白
     *
     * @param provider 厂商标识
     * @return 推送实现
     * @throws BusinessException 厂商标识未注册
     */
    public IMsgPushService get(String provider) {
        AssertUtils.notEmpty(provider, "消息推送厂商不能为空");
        IMsgPushService service = services.get(normalize(provider));
        if (service == null) {
            throw new BusinessException("消息推送厂商[" + provider + "]未注册，可用厂商：" + services.keySet());
        }
        return service;
    }

    /**
     * 是否已注册指定厂商
     *
     * @param provider 厂商标识
     * @return true=已注册
     */
    public boolean contains(String provider) {
        String key = normalize(provider);
        return key != null && services.containsKey(key);
    }

    /**
     * 取默认厂商的推送实现：默认厂商由配置项 {@link ConfigKey#MSG_DEFAULT_PROVIDER} 指定；
     * 未配置时若容器内仅注册了一个实现则自动选用，否则在调用期报错。启动期不校验实现是否存在。
     *
     * @return 推送实现
     * @throws BusinessException 默认厂商未注册或无法确定默认厂商
     */
    public IMsgPushService getDefault() {
        String code = defaultProvider();
        if (normalize(code) == null) {
            if (services.isEmpty()) {
                throw new BusinessException("未注册任何消息推送厂商，请引入消息推送厂商模块后再使用消息推送");
            }
            if (services.size() > 1) {
                throw new BusinessException("未配置默认消息推送厂商[" + ConfigKey.MSG_DEFAULT_PROVIDER + "]，可用厂商：" + services.keySet());
            }
            return services.values().iterator().next();
        }
        return get(code);
    }

    /**
     * 解析默认厂商配置
     *
     * @return 默认厂商标识（可能为空）
     */
    protected String defaultProvider() {
        return configService.getString(ConfigKey.MSG_DEFAULT_PROVIDER);
    }

    /**
     * 规范化厂商标识：去空白、转小写；空值返回 null
     *
     * @param provider 厂商标识
     * @return 规范化后的标识
     */
    private static String normalize(String provider) {
        return provider == null || provider.isBlank() ? null : provider.trim().toLowerCase(Locale.ROOT);
    }
}
