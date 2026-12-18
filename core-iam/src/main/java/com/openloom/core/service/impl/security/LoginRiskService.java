package com.openloom.core.service.impl.security;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.utils.ContextUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 登录风控评估服务：记录失败因子（IP失败数、设备失败数、设备尝试账号集），并按权重评分判定是否要求验证码。
 * <p>
 * 因子数据源：
 * <ul>
 *     <li>账号累计失败：复用 {@code auth:login_retry:{account}}（租户内）</li>
 *     <li>IP失败数：{@code sys_auth:risk:ip_fail:{ip}}（跨租户）</li>
 *     <li>设备尝试账号集：Redis SET {@code sys_auth:risk:dev_accounts:{browserId}}（最多保留50个）</li>
 * </ul>
 * 计数更新走缓存服务原子自增与集合命令，多节点并发不丢计数。
 */
@Component
@XSlf4j
public class LoginRiskService {
    /**
     * 设备尝试账号集的最大保留数量
     */
    private static final int MAX_DEV_ACCOUNTS = 50;
    /**
     * 风控失败计数窗口默认时长（分钟）
     */
    private static final int DEFAULT_WINDOW_MINUTES = 10;

    @Inject
    private ICacheService cacheService;
    @Inject
    private IConfigService configService;

    /**
     * 风控总开关，未配置时默认开启
     *
     * @return 是否启用风控
     */
    public boolean isEnabled() {
        var enabled = configService.getBoolean(ConfigKey.RISK_ENABLED);
        return enabled == null || enabled;
    }

    /**
     * 判定当前登录是否要求行为验证码（失败触发硬规则 + 风险评分双通道）
     *
     * @param account 明文账号
     * @return 要求验证码返回true
     */
    public boolean captchaRequired(String account) {
        if (!isEnabled()) {
            return false;
        }
        int accountFail = getAccountFailCount(account);
        // 硬规则：账号失败次数达到阈值直接要求验证码
        var afterFailCount = configService.getInteger(ConfigKey.CAPTCHA_AFTER_FAIL_COUNT);
        int afterFail = afterFailCount == null ? 1 : afterFailCount;
        if (afterFail > 0 && accountFail >= afterFail) {
            return true;
        }
        // 风险评分：账号失败×W_account + IP失败×W_ip + 设备尝试账号数×W_device
        int ipFail = getCount(Constants.RISK_IP_FAIL_PRE_SYMBOLS + currentIp());
        int devAccounts = getDevAccountCount(currentDeviceId());
        int score = accountFail * getInt(ConfigKey.RISK_WEIGHT_ACCOUNT, 20)
                + ipFail * getInt(ConfigKey.RISK_WEIGHT_IP, 5)
                + devAccounts * getInt(ConfigKey.RISK_WEIGHT_DEVICE, 15);
        int threshold = getInt(ConfigKey.RISK_CAPTCHA_SCORE, 20);
        return score >= threshold;
    }

    /**
     * 记录一次登录失败的风控因子（IP失败数、设备失败数、设备尝试账号集）
     *
     * @param account 明文账号
     */
    public void recordFailure(String account) {
        if (!isEnabled()) {
            return;
        }
        int windowSeconds = getWindowSeconds();
        var ip = currentIp();
        if (StringUtils.isNotEmpty(ip)) {
            increment(Constants.RISK_IP_FAIL_PRE_SYMBOLS + ip, windowSeconds);
        }
        var browserId = currentDeviceId();
        if (StringUtils.isNotEmpty(browserId)) {
            increment(Constants.RISK_DEV_FAIL_PRE_SYMBOLS + browserId, windowSeconds);
            if (StringUtils.isNotEmpty(account)) {
                recordDevAccount(browserId, account, windowSeconds);
            }
        }
    }

    /**
     * 获取指定IP在窗口内的失败次数（供撞库检测复用）
     *
     * @param ip IP地址
     * @return 失败次数
     */
    public int getIpFailCount(String ip) {
        return StringUtils.isEmpty(ip) ? 0 : getCount(Constants.RISK_IP_FAIL_PRE_SYMBOLS + ip);
    }

    /**
     * 获取指定设备在窗口内尝试过的账号数（供撞库检测复用）
     *
     * @param browserId 设备指纹
     * @return 账号数
     */
    public int getDevAccountCount(String browserId) {
        if (StringUtils.isEmpty(browserId)) {
            return 0;
        }
        var accounts = cacheService.setMembers(Constants.RISK_DEV_ACCOUNTS_PRE_SYMBOLS + browserId);
        return accounts == null ? 0 : accounts.size();
    }

    /**
     * 获取账号累计失败次数（复用登录重试计数，租户内）
     *
     * @param account 明文账号
     * @return 失败次数
     */
    private int getAccountFailCount(String account) {
        if (StringUtils.isEmpty(account)) {
            return 0;
        }
        return getCount(Constants.LOGIN_RETRY_COUNT_PRE_SYMBOLS + account);
    }

    private int getCount(String key) {
        if (StringUtils.isEmpty(key)) {
            return 0;
        }
        var val = cacheService.getString(key);
        return StringUtils.isEmpty(val) ? 0 : Integer.parseInt(val);
    }

    private void increment(String key, int windowSeconds) {
        cacheService.increment(key, 1, windowSeconds);
    }

    /**
     * 将账号加入设备尝试账号集（Redis SET 原子去重，超过上限时裁剪多余成员）
     *
     * @param browserId     设备指纹
     * @param account       账号
     * @param windowSeconds 窗口秒数
     */
    private void recordDevAccount(String browserId, String account, int windowSeconds) {
        var key = Constants.RISK_DEV_ACCOUNTS_PRE_SYMBOLS + browserId;
        cacheService.setAdd(key, List.of(account), windowSeconds);
        var members = cacheService.setMembers(key);
        if (members != null && members.size() > MAX_DEV_ACCOUNTS) {
            int excess = members.size() - MAX_DEV_ACCOUNTS;
            var toRemove = new ArrayList<String>();
            for (var item : members) {
                if (toRemove.size() >= excess) {
                    break;
                }
                if (!item.equals(account)) {
                    toRemove.add(item);
                }
            }
            if (!toRemove.isEmpty()) {
                cacheService.setRemove(key, toRemove);
            }
        }
    }

    private int getWindowSeconds() {
        var minutes = configService.getInteger(ConfigKey.RISK_WINDOW_MINUTES);
        int m = minutes == null || minutes <= 0 ? DEFAULT_WINDOW_MINUTES : minutes;
        return m * 60;
    }

    private int getInt(String key, int def) {
        var v = configService.getInteger(key);
        return v == null ? def : v;
    }

    private String currentIp() {
        return ContextUtils.getIp();
    }

    private String currentBrowserId() {
        var ctx = Context.current();
        return ctx == null ? null : ctx.header(Constants.BROWSER_ID_HEADER);
    }

    /**
     * 当前设备标识：browserId 可由客户端伪造/缺失，缺失时降级用IP充当设备维度，
     * 保证设备侧风控因子至少按IP累计，而不是被“不传头”直接绕过
     *
     * @return 设备标识；IP也不可得时返回null
     */
    private String currentDeviceId() {
        var browserId = currentBrowserId();
        if (StringUtils.isNotEmpty(browserId)) {
            return browserId;
        }
        var ip = currentIp();
        return StringUtils.isEmpty(ip) ? null : "ip:" + ip;
    }
}
