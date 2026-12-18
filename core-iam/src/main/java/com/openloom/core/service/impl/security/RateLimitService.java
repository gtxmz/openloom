package com.openloom.core.service.impl.security;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.constant.ValidMsg;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.security.IRateLimiterService;
import com.openloom.core.utils.ContextUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 接口限流场景编排服务：解析@RateLimit注解声明的场景与维度，读取桶参数（配置优先、场景默认值兜底），
 * 组装桶key后委托IRateLimiterService取令牌，被限流时抛出429业务异常
 */
@Component
@XSlf4j
public class RateLimitService {
    @Inject
    private IRateLimiterService rateLimiterService;
    @Inject
    private IConfigService configService;
    @Inject
    private ICacheService cacheService;

    /**
     * 同一IP在窗口内允许出现的最多设备标识数，超过视为伪造轮换并降级到IP维度限流
     */
    private static final int MAX_DEVICES_PER_IP = 5;
    /**
     * 设备标识轮换检测窗口（秒）
     */
    private static final int DEVICE_SWITCH_WINDOW_SECONDS = 600;

    /**
     * 按注解维度检查IP/设备维度限流（供全局路由拦截器调用）
     * <p>
     * ACCOUNT维度在拦截器层无法解析明文账号，此处直接忽略，需在服务内调用checkAccount补查
     *
     * @param scene 限流场景
     * @param dims  参与限流的维度数组
     */
    public void check(RateLimitScene scene, RateLimitDim[] dims) {
        if (!enabled() || dims == null) {
            return;
        }
        for (var dim : dims) {
            String value = switch (dim) {
                case IP -> ContextUtils.getIp();
                case DEVICE -> {
                    var ctx = Context.current();
                    if (ctx == null) {
                        yield null;
                    }
                    var browserId = ctx.header(Constants.BROWSER_ID_HEADER);
                    var ip = ContextUtils.getIp();
                    if (StringUtils.isEmpty(browserId)) {
                        //缺失设备标识时降级到IP维度的设备桶，避免“不带头即不限流”
                        yield StringUtils.isEmpty(ip) ? null : "ip:" + ip;
                    }
                    //同一IP短时间内轮换过多设备标识视为伪造，降级到IP桶，轮换无法刷新限流额度
                    yield isDeviceRotating(ip, browserId) ? "ip:" + ip : browserId;
                }
                case ACCOUNT -> null;
            };
            if (StringUtils.isEmpty(value)) {
                continue;
            }
            acquire(scene, dim, value);
        }
    }

    /**
     * 检查账号维度限流（供服务内解密出明文账号后代码式调用）
     *
     * @param scene   限流场景
     * @param account 明文账号
     */
    public void checkAccount(RateLimitScene scene, String account) {
        if (!enabled() || StringUtils.isEmpty(account)) {
            return;
        }
        acquire(scene, RateLimitDim.ACCOUNT, account);
    }

    /**
     * 判定同一IP是否在窗口内轮换设备标识（browserId 可由客户端伪造，轮换可刷新设备桶）
     * <p>设备集合用 Redis SET 原子登记，多节点并发不丢设备；超出上限时收缩集合，避免无限增长</p>
     *
     * @param ip        IP地址
     * @param browserId 设备标识
     * @return 是否判定为轮换（超过阈值后新设备标识一律视为轮换）
     */
    protected boolean isDeviceRotating(String ip, String browserId) {
        if (StringUtils.isEmpty(ip)) {
            return false;
        }
        var key = Constants.RATE_LIMIT_DEVICE_SWITCH_PRE_SYMBOLS + ip;
        var devices = cacheService.setMembers(key);
        if (devices != null && devices.contains(browserId)) {
            return false;
        }
        cacheService.setAdd(key, List.of(browserId), DEVICE_SWITCH_WINDOW_SECONDS);
        devices = cacheService.setMembers(key);
        if (devices == null) {
            return false;
        }
        boolean rotating = devices.size() > MAX_DEVICES_PER_IP;
        if (rotating) {
            //只保留最近出现的最多 MAX_DEVICES_PER_IP 个设备标识，优先移除当前设备之外的多余成员
            int excess = devices.size() - MAX_DEVICES_PER_IP;
            var toRemove = new ArrayList<String>();
            for (var item : devices) {
                if (toRemove.size() >= excess) {
                    break;
                }
                if (!item.equals(browserId)) {
                    toRemove.add(item);
                }
            }
            if (!toRemove.isEmpty()) {
                cacheService.setRemove(key, toRemove);
            }
        }
        return rotating;
    }

    /**
     * 限流总开关，未配置时默认开启
     *
     * @return 是否启用限流
     */
    protected boolean enabled() {
        var enabled = configService.getBoolean(ConfigKey.RATE_LIMIT_ENABLED);
        return enabled == null || enabled;
    }

    /**
     * 对单个维度取令牌，被拒绝时抛出429业务异常
     *
     * @param scene 限流场景
     * @param dim   限流维度
     * @param value 维度值（IP/设备指纹/账号）
     */
    protected void acquire(RateLimitScene scene, RateLimitDim dim, String value) {
        var configPre = ConfigKey.RATE_LIMIT_PRE + scene.getKeyName() + "." + dim.getInfix();
        var capacity = configService.getInteger(configPre + "-capacity");
        if (capacity == null) {
            capacity = scene.defaultCapacity(dim);
        }
        var rate = configService.getFloat(configPre + "-rate");
        double refillPerSecond = rate == null ? scene.defaultRate(dim) : rate.doubleValue();
        // 容量或速率小于等于0表示该维度不限流
        if (capacity <= 0 || refillPerSecond <= 0) {
            return;
        }
        var keyPre = dim == RateLimitDim.ACCOUNT ? Constants.RATE_LIMIT_ACCOUNT_PRE_SYMBOLS : Constants.RATE_LIMIT_PRE_SYMBOLS;
        // 账号维度key经getFinalKey拼接租户id隔离；IP/设备维度key为sys_前缀，跨租户全局共享
        var bucketKey = cacheService.getFinalKey(keyPre + scene.getKeyName() + ":" + dim.getInfix() + ":" + value);
        if (!rateLimiterService.tryAcquire(bucketKey, capacity, refillPerSecond)) {
            log.warn("==> 触发限流：场景[{}]维度[{}]值[{}]", scene.getKeyName(), dim.getInfix(), value);
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, ValidMsg.RATE_LIMITED);
        }
    }
}
